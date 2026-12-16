package com.mrgregles.bsp_staff_panel;

import com.mrgregles.bsp_staff_panel.auth.Auth;
import com.mrgregles.bsp_staff_panel.auth.DeviceLabel;
import com.mrgregles.bsp_staff_panel.auth.Rank;
import com.mrgregles.bsp_staff_panel.crypto.Base32;
import com.mrgregles.bsp_staff_panel.crypto.SecretBox;
import com.mrgregles.bsp_staff_panel.crypto.Totp;
import com.mrgregles.bsp_staff_panel.store.Account;
import com.mrgregles.bsp_staff_panel.store.MemoryStore;
import com.mrgregles.bsp_staff_panel.store.PanelStore;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.concurrent.atomic.AtomicLong;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Trusted devices (SU-231, D996 to D999): a login made with "Trust this device for 30 days" ticked lasts 30 days from
 * the login for every rank, never lengthened by use; three at most per staff member, the one used longest ago forgotten
 * for a fourth; listed for their owner and for Owners, forgotten one by one or all at once; ended by every reset, rank or
 * power change and removal; still bound to the Cloudflare identity. Untrusted logins keep their rank's length.
 */
class TrustedDevicesTest {
    private static final String PW = "frost-wolf-lantern-9";
    private static final long SECOND = 1_000L, MINUTE = 60_000L, HOUR = 60 * MINUTE, DAY = 24 * HOUR;
    private static final String IPHONE = "Mozilla/5.0 (iPhone; CPU iPhone OS 18_1 like Mac OS X) AppleWebKit/605.1.15 (KHTML, like Gecko) Version/18.1 Mobile/15E148 Safari/604.1";
    private static final String WINDOWS_CHROME = "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0.0.0 Safari/537.36";
    private static final String MAC_FIREFOX = "Mozilla/5.0 (Macintosh; Intel Mac OS X 14.7; rv:133.0) Gecko/20100101 Firefox/133.0";
    private static final String ANDROID_EDGE = "Mozilla/5.0 (Linux; Android 14; Pixel 8) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0.0.0 Mobile Safari/537.36 EdgA/131.0.0.0";
    private MemoryStore store;
    private AtomicLong clock;
    private Auth auth;
    private String ownerSecret;

    @BeforeEach
    void setUp() throws Exception {
        store = new MemoryStore();
        clock = new AtomicLong(1_800_000_000_000L);
        auth = new Auth(store, new SecretBox(SecretBox.newKey()), clock::get, 1000);
        store.init();
        ownerSecret = setUpAccount(auth.createOwner("owner@bsp.test", "Mrgregles"));
    }

    private String code(String secret) {
        return Totp.format(Totp.code(Base32.decode(secret), Totp.step(clock.get())));
    }

    private String setUpAccount(Auth.NewLink link) throws Exception {
        String secret = Auth.newAuthenticator(link.account().email)[0];
        auth.completeSetup(link.token(), link.account().email, PW, secret, code(secret));
        return secret;
    }

    private Account account(String email) throws Exception {
        return store.accountByEmail(email).orElseThrow();
    }

    /** A login with the next authenticator code (a code works once). */
    private Auth.Login login(String email, String secret, boolean trust, String userAgent) throws Exception {
        clock.addAndGet(31_000);
        Auth.Login l = auth.login(email, PW, code(secret), trust, userAgent);
        assertEquals(Auth.Outcome.OK, l.outcome());
        return l;
    }

    private interface Change {
        void run() throws Exception;
    }

    private String staff(String email, String name, Rank rank) throws Exception {
        return setUpAccount(auth.addStaff(account("owner@bsp.test"), email, name, rank));
    }

    @Test
    void a_trusted_login_lasts_30_days_for_every_rank_and_an_untrusted_one_keeps_its_length() throws Exception {
        String modSecret = staff("mod@bsp.test", "Ana_Mod", Rank.MODERATOR);
        Auth.Login ownerTrusted = login("owner@bsp.test", ownerSecret, true, IPHONE);
        long t0 = clock.get();
        Auth.Login ownerPlain = login("owner@bsp.test", ownerSecret, false, WINDOWS_CHROME);
        Auth.Login modTrusted = login("mod@bsp.test", modSecret, true, MAC_FIREFOX);
        Auth.Login modPlain = login("mod@bsp.test", modSecret, false, MAC_FIREFOX);
        assertTrue(ownerTrusted.trusted() && !ownerPlain.trusted());
        assertEquals(30 * DAY, ownerTrusted.cookieMs(), "the cookie lasts as long as the trusted login");
        assertEquals(48 * HOUR, ownerPlain.cookieMs());
        assertEquals(7 * DAY, modPlain.cookieMs());

        clock.addAndGet(48 * HOUR + MINUTE);
        assertTrue(auth.check(ownerPlain.token(), "owner@bsp.test").isEmpty(), "an Owner's untrusted login still ends after 48 hours (D281)");
        assertTrue(auth.check(ownerTrusted.token(), "owner@bsp.test").isPresent(), "a trusted one goes on (D997: every rank)");
        clock.addAndGet(5 * DAY);
        assertTrue(auth.check(modPlain.token(), "mod@bsp.test").isEmpty(), "a Moderator's untrusted login still ends after 7 days");
        assertTrue(auth.check(modTrusted.token(), "mod@bsp.test").isPresent());
        clock.set(t0 + 30 * DAY - MINUTE);
        assertTrue(auth.check(ownerTrusted.token(), "owner@bsp.test").isPresent());
        clock.set(t0 + 30 * DAY + MINUTE);
        assertTrue(auth.check(ownerTrusted.token(), "owner@bsp.test").isEmpty(), "after 30 days a full login again (D996)");
        clock.set(t0 + 30 * DAY + 3 * MINUTE); // the Moderator logged in a minute after
        assertTrue(auth.check(modTrusted.token(), "mod@bsp.test").isEmpty());
    }

    @Test
    void using_a_trusted_device_never_lengthens_its_30_days() throws Exception {
        Auth.Login t = login("owner@bsp.test", ownerSecret, true, IPHONE);
        for (int day = 1; day < 30; day++) {
            clock.addAndGet(DAY);
            assertTrue(auth.check(t.token(), "owner@bsp.test").isPresent(), "day " + day);
        }
        clock.addAndGet(DAY + MINUTE);
        assertTrue(auth.check(t.token(), "owner@bsp.test").isEmpty(), "used every day, it still ends 30 days after the login");
    }

    @Test
    void a_trusted_login_still_works_only_for_its_cloudflare_identity() throws Exception {
        Auth.Login t = login("owner@bsp.test", ownerSecret, true, IPHONE);
        assertTrue(auth.check(t.token(), "thief@bsp.test").isEmpty(), "a copied cookie under another identity is refused");
        assertTrue(auth.check(t.token(), "owner@bsp.test").isEmpty(), "and the trusted login is ended");
        assertTrue(auth.devices(account("owner@bsp.test"), t.token()).isEmpty());
    }

    @Test
    void three_trusted_devices_at_most_and_a_fourth_forgets_the_one_used_longest_ago() throws Exception {
        Auth.Login a = login("owner@bsp.test", ownerSecret, true, IPHONE);
        Auth.Login b = login("owner@bsp.test", ownerSecret, true, WINDOWS_CHROME);
        Auth.Login c = login("owner@bsp.test", ownerSecret, true, MAC_FIREFOX);
        clock.addAndGet(2 * HOUR);
        assertTrue(auth.check(a.token(), "owner@bsp.test").isPresent(), "the iPhone is used again, so it is not the oldest in use");
        assertTrue(auth.check(c.token(), "owner@bsp.test").isPresent());
        Auth.Login d = login("owner@bsp.test", ownerSecret, true, ANDROID_EDGE);
        assertTrue(auth.check(b.token(), "owner@bsp.test").isEmpty(), "Windows, used longest ago, is forgotten (D998)");
        for (Auth.Login kept : List.of(a, c, d)) {
            assertTrue(auth.check(kept.token(), "owner@bsp.test").isPresent());
        }
        List<Auth.Device> devices = auth.devices(account("owner@bsp.test"), d.token());
        assertEquals(List.of("Edge on Android", "Firefox on Mac", "Safari on iPhone"), devices.stream().map(Auth.Device::label).toList(), "newest first");
        assertTrue(devices.get(0).current() && !devices.get(1).current(), "the device asking is marked");
        assertTrue(store.log(0, 50).stream().anyMatch(l -> l.what().startsWith("forgot the trusted device Chrome on Windows, used longest ago")), "and the panel's log says so");

        Auth.Login plain = login("owner@bsp.test", ownerSecret, false, WINDOWS_CHROME);
        assertEquals(3, auth.devices(account("owner@bsp.test"), plain.token()).size(), "an untrusted login is not a trusted device and takes no place");
    }

    @Test
    void last_used_is_written_at_most_once_an_hour() throws Exception {
        Auth.Login t = login("owner@bsp.test", ownerSecret, true, IPHONE);
        long trustedAt = auth.devices(account("owner@bsp.test"), t.token()).get(0).lastUsedAt();
        clock.addAndGet(30 * MINUTE);
        auth.check(t.token(), "owner@bsp.test");
        assertEquals(trustedAt, auth.devices(account("owner@bsp.test"), t.token()).get(0).lastUsedAt(), "not written within the hour");
        clock.addAndGet(31 * MINUTE);
        auth.check(t.token(), "owner@bsp.test");
        assertEquals(clock.get(), auth.devices(account("owner@bsp.test"), t.token()).get(0).lastUsedAt());
    }

    @Test
    void a_staff_member_forgets_one_device_or_all_and_each_forgotten_login_ends() throws Exception {
        String modSecret = staff("mod@bsp.test", "Ana_Mod", Rank.MODERATOR);
        Auth.Login phone = login("mod@bsp.test", modSecret, true, IPHONE);
        Auth.Login pc = login("mod@bsp.test", modSecret, true, WINDOWS_CHROME);
        Account ana = account("mod@bsp.test");
        Auth.Device pcDevice = auth.devices(ana, phone.token()).stream().filter(x -> x.label().equals("Chrome on Windows")).findFirst().orElseThrow();
        assertFalse(pcDevice.id().isEmpty() || pc.token().contains(pcDevice.id()), "a device's id gives nothing of its login away");
        auth.forget(ana, pcDevice.id());
        assertTrue(auth.check(pc.token(), "mod@bsp.test").isEmpty(), "the forgotten device must log in again");
        assertTrue(auth.check(phone.token(), "mod@bsp.test").isPresent());
        assertThrows(Auth.Refused.class, () -> auth.forget(ana, pcDevice.id()), "forgotten once");
        assertThrows(Auth.Refused.class, () -> auth.forget(ana, "made-up"));

        Auth.Login again = login("mod@bsp.test", modSecret, true, WINDOWS_CHROME);
        assertEquals(2, auth.forgetAll(ana));
        assertTrue(auth.check(phone.token(), "mod@bsp.test").isEmpty() && auth.check(again.token(), "mod@bsp.test").isEmpty(), "FORGET ALL ends every trusted login, this one too");
        assertTrue(store.log(0, 50).stream().anyMatch(l -> l.who().equals("mod@bsp.test") && l.what().equals("forgot all their trusted devices (2)")));
    }

    @Test
    void owners_see_and_forget_staff_devices_and_nobody_else_can() throws Exception {
        String modSecret = staff("mod@bsp.test", "Ana_Mod", Rank.MODERATOR);
        String admSecret = staff("admin@bsp.test", "Big_Admin", Rank.ADMIN);
        Auth.Login phone = login("mod@bsp.test", modSecret, true, IPHONE);
        Auth.Login pc = login("mod@bsp.test", modSecret, true, WINDOWS_CHROME);
        Account owner = account("owner@bsp.test"), ana = account("mod@bsp.test"), big = account("admin@bsp.test");
        login("admin@bsp.test", admSecret, true, MAC_FIREFOX);

        List<Auth.Device> seen = auth.devicesOf(owner, ana.id);
        assertEquals(2, seen.size());
        assertTrue(seen.stream().noneMatch(Auth.Device::current), "an Owner's view marks none as theirs");
        assertThrows(Auth.Refused.class, () -> auth.devicesOf(big, ana.id), "an Admin cannot see another's devices");
        assertThrows(Auth.Refused.class, () -> auth.forget(ana, big.id, "x"), "a Moderator cannot forget another's");
        assertThrows(Auth.Refused.class, () -> auth.devicesOf(owner, owner.id), "an Owner's own are on their own login, not in Staff accounts");

        auth.forget(owner, ana.id, seen.stream().filter(x -> x.label().equals("Safari on iPhone")).findFirst().orElseThrow().id());
        assertTrue(auth.check(phone.token(), "mod@bsp.test").isEmpty());
        assertTrue(auth.check(pc.token(), "mod@bsp.test").isPresent());
        assertEquals(1, auth.forgetAll(owner, ana.id));
        assertTrue(auth.check(pc.token(), "mod@bsp.test").isEmpty());
        assertEquals(1, auth.devicesOf(owner, big.id).size(), "another's devices are untouched");
        assertTrue(store.log(0, 50).stream().anyMatch(l -> l.who().equals("owner@bsp.test") && l.what().equals("forgot a trusted device of mod@bsp.test: Safari on iPhone")));
    }

    @Test
    void every_reset_rank_or_power_change_and_removal_forgets_trusted_devices() throws Exception {
        String modSecret = staff("mod@bsp.test", "Ana_Mod", Rank.MODERATOR);
        Account owner = account("owner@bsp.test");
        long ana = account("mod@bsp.test").id;
        List<Change> changes = List.of(
                () -> auth.setItemsPower(owner, ana, true),
                () -> auth.setBankPower(owner, ana, true),
                () -> auth.setBountyPower(owner, ana, true),
                () -> auth.setRank(owner, ana, Rank.ADMIN),
                () -> auth.resetAuthenticator(owner, ana));
        for (Change change : changes) {
            Auth.Login l = login("mod@bsp.test", modSecret, true, IPHONE);
            change.run();
            assertTrue(auth.check(l.token(), "mod@bsp.test").isEmpty());
            assertTrue(store.trustedSessionsOf(ana).isEmpty(), "no trusted device is left");
        }
    }

    @Test
    void a_reset_login_and_a_removal_forget_trusted_devices_too() throws Exception {
        String modSecret = staff("mod@bsp.test", "Ana_Mod", Rank.MODERATOR);
        Account owner = account("owner@bsp.test");
        long ana = account("mod@bsp.test").id;
        login("mod@bsp.test", modSecret, true, IPHONE);
        Auth.NewLink fresh = auth.resetLogin(owner, ana);
        assertTrue(store.trustedSessionsOf(ana).isEmpty());
        String secret = setUpAccount(fresh);
        login("mod@bsp.test", secret, true, IPHONE);
        auth.remove(owner, ana);
        assertTrue(store.trustedSessionsOf(ana).isEmpty());
        login("owner@bsp.test", ownerSecret, true, IPHONE);
        auth.resetFromConsole("owner@bsp.test", false);
        assertTrue(store.trustedSessionsOf(owner.id).isEmpty(), "the console's reset of an Owner too");
    }

    @Test
    void logging_out_ends_the_trust_on_that_device() throws Exception {
        Auth.Login t = login("owner@bsp.test", ownerSecret, true, IPHONE);
        auth.logout(t.token());
        assertTrue(auth.devices(account("owner@bsp.test"), "").isEmpty());
    }

    @Test
    void owners_see_new_trusted_devices_since_their_last_visit() throws Exception {
        String modSecret = staff("mod@bsp.test", "Ana_Mod", Rank.MODERATOR);
        long since = clock.get();
        login("mod@bsp.test", modSecret, true, IPHONE);
        login("mod@bsp.test", modSecret, false, WINDOWS_CHROME);
        List<PanelStore.LogLine> lines = auth.trustedSince(since);
        assertEquals(1, lines.size(), "only trusted logins");
        assertEquals("mod@bsp.test", lines.get(0).who());
        assertEquals("trusted a device (Safari on iPhone) for 30 days", lines.get(0).what());
    }

    @Test
    void run_out_trusted_logins_take_no_place_and_are_cleared() throws Exception {
        login("owner@bsp.test", ownerSecret, true, IPHONE);
        login("owner@bsp.test", ownerSecret, true, WINDOWS_CHROME);
        login("owner@bsp.test", ownerSecret, true, MAC_FIREFOX);
        clock.addAndGet(31 * DAY);
        Auth.Login fresh = login("owner@bsp.test", ownerSecret, true, ANDROID_EDGE);
        assertEquals(1, store.trustedSessionsOf(account("owner@bsp.test").id).size(), "the three run-out ones are cleared, not counted");
        assertTrue(store.log(0, 50).stream().noneMatch(l -> l.what().contains("used longest ago")), "and none is 'forgotten'");
        assertTrue(auth.check(fresh.token(), "owner@bsp.test").isPresent());
    }

    @Test
    void the_plain_login_is_untrusted_as_before() throws Exception {
        clock.addAndGet(31_000);
        Auth.Login l = auth.login("owner@bsp.test", PW, code(ownerSecret));
        assertFalse(l.trusted());
        assertTrue(auth.devices(account("owner@bsp.test"), l.token()).isEmpty());
    }

    @Test
    void an_owner_s_last_visit_counts_from_the_end_of_the_previous_one_not_from_a_login() throws Exception {
        Account owner = account("owner@bsp.test");
        login("owner@bsp.test", ownerSecret, true, IPHONE);
        owner = account("owner@bsp.test");
        assertEquals(owner.previousLoginAt, auth.visitSince(owner), "never seen this way: from the previous login, as before (D1021)");
        long firstSince = owner.previousLoginAt;
        clock.addAndGet(30 * MINUTE);
        assertEquals(firstSince, auth.visitSince(account("owner@bsp.test")), "a reload within the hour is the same visit");
        long lastSeen = clock.get();
        login("owner@bsp.test", ownerSecret, false, WINDOWS_CHROME); // an account change between visits (store.update) keeps the visit
        clock.set(lastSeen + 59 * MINUTE);
        assertEquals(firstSince, auth.visitSince(account("owner@bsp.test")), "59 minutes on: still the same visit");
        long seenAgain = clock.get();
        clock.addAndGet(3 * HOUR);
        assertEquals(seenAgain, auth.visitSince(account("owner@bsp.test")), "after an hour away: from when the previous visit was last seen, though no login happened");
        clock.addAndGet(20 * SECOND);
        assertEquals(seenAgain, auth.visitSince(account("owner@bsp.test")));
        assertEquals(clock.get() - 20 * SECOND, account("owner@bsp.test").seenAt, "last seen is written at most once a minute");
    }

    @Test
    void a_device_is_named_from_its_browser() {
        assertEquals("Safari on iPhone", DeviceLabel.of(IPHONE));
        assertEquals("Chrome on Windows", DeviceLabel.of(WINDOWS_CHROME));
        assertEquals("Firefox on Mac", DeviceLabel.of(MAC_FIREFOX));
        assertEquals("Edge on Android", DeviceLabel.of(ANDROID_EDGE));
        assertEquals("Chrome on iPad", DeviceLabel.of("Mozilla/5.0 (iPad; CPU OS 17_0 like Mac OS X) AppleWebKit/605.1.15 (KHTML, like Gecko) CriOS/131.0 Mobile/15E148 Safari/604.1"));
        assertEquals("Samsung Internet on Android", DeviceLabel.of("Mozilla/5.0 (Linux; Android 14) AppleWebKit/537.36 (KHTML, like Gecko) SamsungBrowser/26.0 Chrome/122.0 Mobile Safari/537.36"));
        assertEquals("Opera on Linux", DeviceLabel.of("Mozilla/5.0 (X11; Linux x86_64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/130.0 Safari/537.36 OPR/115.0"));
        assertEquals("A browser", DeviceLabel.of(null));
        assertEquals("A browser", DeviceLabel.of("curl/8.4.0"));
        assertTrue(DeviceLabel.of("x".repeat(500)).length() <= DeviceLabel.MAX);
    }
}
