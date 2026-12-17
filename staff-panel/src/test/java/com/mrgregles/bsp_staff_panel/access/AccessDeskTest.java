package com.mrgregles.bsp_staff_panel.access;

import com.google.gson.JsonObject;
import com.mrgregles.bsp_staff_panel.alerts.Letters;
import com.mrgregles.bsp_staff_panel.alerts.QuietTimes;
import com.mrgregles.bsp_staff_panel.auth.Rank;
import com.mrgregles.bsp_staff_panel.store.Account;
import com.mrgregles.bsp_staff_panel.store.MemoryStore;
import org.junit.jupiter.api.Test;

import java.util.concurrent.atomic.AtomicLong;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** The ACCESS page's rules (VA-SU1, SU-254; D1067 to D1070, D1073), against the stand-in proxy. */
class AccessDeskTest {
    private final AtomicLong clock = new AtomicLong(1_797_518_400_000L);
    private final MemoryStore store = new MemoryStore();
    private final FakeProxy proxy = new FakeProxy(clock::get, false);
    private final ProxyLink link = new ProxyLink(proxy, proxy, null, clock::get, 2000);
    private final QuietTimes quiet = new QuietTimes(clock::get, store, Letters.UK);
    private final AccessDesk desk;

    AccessDeskTest() {
        proxy.publishTo(link::onStateMessage);
        link.refresh();
        desk = new AccessDesk(link, () -> quiet, store, clock::get);
    }

    private static Account who(String name, Rank rank) {
        Account a = new Account();
        a.mcName = name;
        a.email = name.toLowerCase() + "@bsp.test";
        a.rank = rank;
        return a;
    }

    private final Account owner = who("Mrgregles", Rank.OWNER), admin = who("Ravenna", Rank.ADMIN), mod = who("Pebble", Rank.MODERATOR);

    private static boolean ok(JsonObject o) {
        return o.get("ok").getAsBoolean();
    }

    private static String msg(JsonObject o) {
        return o.has("message") ? o.get("message").getAsString() : "";
    }

    private boolean maintenanceOn() {
        return link.state().orElseThrow().maintenance().on();
    }

    @Test
    void each_rank_does_what_d1067_says_and_everyone_sees_it() {
        JsonObject seen = desk.json(mod);
        assertTrue(seen.get("reporting").getAsBoolean());
        assertEquals(4, seen.getAsJsonObject("state").getAsJsonArray("allowed").size(), "Moderators see the allow list");
        assertFalse(seen.getAsJsonObject("can").get("maintenance").getAsBoolean());
        assertFalse(seen.getAsJsonObject("can").get("allow").getAsBoolean());
        assertFalse(seen.getAsJsonObject("can").get("whitelist").getAsBoolean());
        assertTrue(desk.json(admin).getAsJsonObject("can").get("maintenance").getAsBoolean());
        assertFalse(desk.json(admin).getAsJsonObject("can").get("whitelist").getAsBoolean());
        assertTrue(desk.json(owner).getAsJsonObject("can").get("whitelist").getAsBoolean());

        assertTrue(msg(desk.maintenance(mod, "on", 60, false, false)).startsWith("Only Admins and Owners"));
        assertTrue(msg(desk.allow(mod, true, "kestrelwing", false)).startsWith("Only Admins and Owners"));
        assertTrue(msg(desk.whitelist(admin, true, false)).startsWith("Only Owners"));
        assertTrue(msg(desk.whitelist(mod, true, true)).startsWith("Only Owners"));
        assertFalse(maintenanceOn());
        assertFalse(link.state().orElseThrow().whitelist().on());

        assertTrue(ok(desk.allow(admin, true, "kestrelwing", false)), "an Admin adds with one press");
        assertTrue(link.state().orElseThrow().allowed().stream().anyMatch(p -> p.name().equals("kestrelwing")));
        assertTrue(ok(desk.whitelist(owner, true, false)), "first press arms");
        assertTrue(ok(desk.whitelist(owner, true, true)));
        assertTrue(link.state().orElseThrow().whitelist().on());
        assertEquals("Mrgregles (Staff Panel)", link.state().orElseThrow().whitelist().by());
        assertTrue(ok(desk.whitelist(owner, false, false)), "off with one press");
        assertFalse(link.state().orElseThrow().whitelist().on());
    }

    @Test
    void on_and_remove_take_two_presses_within_3_s_by_the_same_person_for_the_same_change() {
        JsonObject first = desk.maintenance(admin, "on", 120, false, false);
        assertTrue(first.get("armed").getAsBoolean());
        assertFalse(maintenanceOn(), "nothing sent on the first press");
        assertFalse(ok(desk.maintenance(owner, "on", 120, false, true)), "someone else's second press does not count");
        assertFalse(ok(desk.maintenance(admin, "on", 60, false, true)), "another end is another change");
        desk.maintenance(admin, "on", 120, false, false);
        clock.addAndGet(AccessDesk.SURE_MS + 1);
        JsonObject late = desk.maintenance(admin, "on", 120, false, true);
        assertFalse(ok(late));
        assertTrue(msg(late).startsWith("The first press was more than 3 s ago"));
        assertFalse(maintenanceOn());
        assertFalse(ok(desk.maintenance(admin, "on", 120, false, true)), "a refused second press arms nothing");
        desk.maintenance(admin, "on", 120, false, false);
        clock.addAndGet(AccessDesk.SURE_MS);
        JsonObject done = desk.maintenance(admin, "on", 120, false, true);
        assertTrue(ok(done), done.toString());
        assertTrue(done.get("answered").getAsBoolean());
        assertTrue(msg(done).startsWith("[Access] Maintenance is on for 2 h"));
        assertTrue(maintenanceOn());
        assertEquals(clock.get() + 120 * 60_000L, link.state().orElseThrow().maintenance().until());
        assertTrue(msg(desk.maintenance(admin, "on", 60, false, false)).contains("already on: use CHANGE END"));
        assertTrue(ok(desk.maintenance(admin, "off", 0, false, false)), "off with one press");
        assertFalse(maintenanceOn());
        assertTrue(msg(desk.maintenance(admin, "off", 0, false, false)).contains("already off"));

        assertTrue(desk.allow(admin, false, "Mossfoot", false).get("armed").getAsBoolean(), "remove arms first");
        assertTrue(link.state().orElseThrow().allowed().stream().anyMatch(p -> p.name().equals("Mossfoot")));
        assertTrue(ok(desk.allow(admin, false, "mossfoot", true)), "the same name, any case");
        assertFalse(link.state().orElseThrow().allowed().stream().anyMatch(p -> p.name().equals("Mossfoot")));
        assertFalse(ok(desk.allow(admin, true, "no spaces", false)));
        assertFalse(ok(desk.maintenance(admin, "on", ProxyLink.MAX_MINUTES + 1, false, false)));
        assertFalse(ok(desk.maintenance(admin, "sideways", 0, false, false)));
    }

    @Test
    void the_alert_pause_follows_network_maintenance_only_when_this_page_started_it() throws Exception {
        desk.maintenance(owner, "on", 30, true, false);
        assertTrue(ok(desk.maintenance(owner, "on", 30, true, true)));
        assertEquals(QuietTimes.Mode.MAINTENANCE, quiet.state().mode(), "the tick turned the alerts' maintenance on (D1069)");
        assertTrue(desk.alertsLinked());
        assertTrue(ok(desk.maintenance(owner, "off", 0, false, false)));
        assertEquals(QuietTimes.Mode.ON, quiet.state().mode(), "off ends the pause it started");
        assertFalse(desk.alertsLinked());

        desk.maintenance(owner, "on", 0, false, false);
        desk.maintenance(owner, "on", 0, false, true);
        assertEquals(QuietTimes.Mode.ON, quiet.state().mode(), "no tick: alerts untouched");
        desk.maintenance(owner, "off", 0, false, false);

        quiet.setMode("Ravenna", "ravenna@bsp.test", "PAUSED", true);
        desk.maintenance(owner, "on", 0, true, false);
        desk.maintenance(owner, "on", 0, true, true);
        assertEquals(QuietTimes.Mode.PAUSED, quiet.state().mode(), "alerts already paused are left as they are");
        assertFalse(desk.alertsLinked());
        desk.maintenance(owner, "off", 0, false, false);
        assertEquals(QuietTimes.Mode.PAUSED, quiet.state().mode(), "and not this page's to end");
        quiet.setMode("Ravenna", "ravenna@bsp.test", "ON", false);

        desk.maintenance(owner, "on", 30, true, false);
        desk.maintenance(owner, "on", 30, true, true);
        assertEquals(QuietTimes.Mode.MAINTENANCE, quiet.state().mode());
        clock.addAndGet(30 * 60_000L);
        proxy.tick(); // the proxy's own time limit ends it
        assertFalse(maintenanceOn());
        assertEquals(QuietTimes.Mode.ON, quiet.state().mode(), "the time limit ends the pause too");

        desk.maintenance(owner, "on", 0, true, false);
        desk.maintenance(owner, "on", 0, true, true);
        clock.addAndGet(60_000L);
        quiet.setMode("Ravenna", "ravenna@bsp.test", "MAINTENANCE", false); // 6 more hours by hand: the same pause, kept
        assertTrue(desk.alertsLinked());
        desk.maintenance(owner, "off", 0, false, false);
        assertEquals(QuietTimes.Mode.ON, quiet.state().mode(), "the pause given 6 more hours by hand is still this page's to end");

        desk.maintenance(owner, "on", 0, true, false);
        desk.maintenance(owner, "on", 0, true, true);
        clock.addAndGet(60_000L);
        quiet.setMode("Ravenna", "ravenna@bsp.test", "ON", false);
        quiet.setMode("Ravenna", "ravenna@bsp.test", "MAINTENANCE", false); // a new pause of someone else's
        desk.maintenance(owner, "off", 0, false, false);
        assertEquals(QuietTimes.Mode.MAINTENANCE, quiet.state().mode(), "a pause someone else started stays");
    }

    @Test
    void change_end_goes_off_and_on_again_and_keeps_the_alert_pause() {
        desk.maintenance(admin, "on", 60, true, false);
        desk.maintenance(admin, "on", 60, true, true);
        long since = quiet.state().since();
        assertTrue(msg(desk.maintenance(admin, "change", 0, false, true)).startsWith("The first press"), "two presses (R4)");
        assertTrue(desk.maintenance(admin, "change", 0, false, false).get("armed").getAsBoolean());
        clock.addAndGet(1000);
        JsonObject changed = desk.maintenance(admin, "change", 0, false, true);
        assertTrue(ok(changed), changed.toString());
        assertTrue(maintenanceOn());
        assertEquals(0L, link.state().orElseThrow().maintenance().until(), "no end now");
        assertEquals(clock.get() + 60_000L, link.state().orElseThrow().maintenance().warningEndsAt(), "the warning runs again");
        assertEquals(QuietTimes.Mode.MAINTENANCE, quiet.state().mode(), "the off in between ended no alert pause");
        assertEquals(since, quiet.state().since());
        assertTrue(desk.alertsLinked());
        assertTrue(store.log(0, 50).stream().anyMatch(l -> l.what().startsWith("ACCESS: changed the end of network maintenance: on again with no end")),
                "logged (D1073)");
    }

    @Test
    void nothing_goes_while_the_proxy_is_quiet_and_no_answer_is_said_plainly() {
        clock.addAndGet(ProxyLink.STALE_MS);
        assertFalse(desk.json(owner).get("reporting").getAsBoolean());
        assertEquals("The proxy isn't reporting, so nothing was sent.", msg(desk.maintenance(owner, "off", 0, false, false)));
        assertEquals("The proxy isn't reporting, so nothing was sent.", msg(desk.whitelist(owner, true, false)));
        assertEquals("The proxy isn't reporting, so nothing was sent.", msg(desk.allow(owner, true, "kestrelwing", false)));
        link.refresh();
        assertTrue(link.reporting());
        proxy.silent(true);
        JsonObject o = desk.allow(owner, true, "kestrelwing", false);
        assertFalse(ok(o));
        assertFalse(o.get("answered").getAsBoolean());
        assertTrue(msg(o).startsWith("The proxy didn't answer within 2 s"), msg(o));
        assertTrue(store.log(0, 50).stream().anyMatch(l -> l.what().startsWith("ACCESS: put kestrelwing on the allow list (The proxy didn't answer")), "logged");
        proxy.silent(false);
        JsonObject twice = desk.allow(owner, true, "Kestrel_", false);
        assertFalse(ok(twice));
        assertTrue(twice.get("answered").getAsBoolean());
        assertEquals("[Access] Kestrel_ is already on the allow list.", msg(twice), "the proxy's refusal, as it says it");
        assertTrue(store.log(0, 50).stream().anyMatch(l -> l.what().equals("ACCESS: put Kestrel_ on the allow list (proxy refused: [Access] Kestrel_ is already on the allow list.)")));
    }

    @Test
    void an_off_whose_answer_was_lost_still_ends_the_pause_with_the_next_state() {
        desk.maintenance(admin, "on", 0, true, false);
        desk.maintenance(admin, "on", 0, true, true);
        assertTrue(desk.alertsLinked());
        proxy.lost("maintenance_off");
        JsonObject off = desk.maintenance(admin, "off", 0, false, false);
        assertFalse(off.get("answered").getAsBoolean());
        assertEquals(QuietTimes.Mode.MAINTENANCE, quiet.state().mode(), "the panel still holds 'on': nothing ends yet");
        clock.addAndGet(60_000L);
        proxy.tick(); // the once-a-minute state says off
        assertEquals(QuietTimes.Mode.ON, quiet.state().mode(), "the next state ends the pause, even with no change heard");
        assertFalse(desk.alertsLinked());
    }

    @Test
    void change_end_goes_on_after_an_unanswered_off_and_keeps_the_pause_after_an_unanswered_on() {
        desk.maintenance(admin, "on", 60, true, false);
        desk.maintenance(admin, "on", 60, true, true);
        proxy.lost("maintenance_off"); // done by the proxy, answer lost everywhere
        desk.maintenance(admin, "change", 30, false, false);
        JsonObject r = desk.maintenance(admin, "change", 30, false, true);
        assertTrue(ok(r), "the on went anyway: " + r);
        assertTrue(maintenanceOn());
        assertEquals(QuietTimes.Mode.MAINTENANCE, quiet.state().mode());

        proxy.lost("maintenance_on"); // the on is done, its answer lost everywhere: the panel still holds the off
        desk.maintenance(admin, "change", 0, false, false);
        JsonObject lost = desk.maintenance(admin, "change", 0, false, true);
        assertFalse(ok(lost));
        assertTrue(msg(lost).contains("didn't answer turning it on again"), msg(lost));
        assertFalse(maintenanceOn(), "the panel heard the off only");
        assertEquals(QuietTimes.Mode.MAINTENANCE, quiet.state().mode(), "no pause ends on a state that may be stale");
        clock.addAndGet(60_000L);
        proxy.tick(); // the proxy's next state: on
        assertTrue(maintenanceOn());
        assertEquals(QuietTimes.Mode.MAINTENANCE, quiet.state().mode(), "on: the pause stays");
        assertTrue(desk.alertsLinked());
    }

    @Test
    void two_change_ends_at_once_never_end_the_pause_between_them() throws Exception {
        desk.maintenance(admin, "on", 60, true, false);
        desk.maintenance(admin, "on", 60, true, true);
        desk.maintenance(admin, "change", 30, false, false);
        desk.maintenance(owner, "change", 0, false, false);
        Thread a = new Thread(() -> desk.maintenance(admin, "change", 30, false, true));
        Thread b = new Thread(() -> desk.maintenance(owner, "change", 0, false, true));
        a.start();
        b.start();
        a.join(10_000);
        b.join(10_000);
        clock.addAndGet(60_000L);
        proxy.tick();
        if (maintenanceOn()) {
            assertEquals(QuietTimes.Mode.MAINTENANCE, quiet.state().mode(), "still on: the pause stays");
        } else {
            assertEquals(QuietTimes.Mode.ON, quiet.state().mode(), "left off: the pause ended with it");
        }
    }

    @Test
    void any_name_already_listed_can_be_removed_and_an_undashed_uuid_cannot() {
        proxy.consoleAdd(".BedrockSteve");
        clock.addAndGet(60_000L);
        proxy.tick();
        assertTrue(desk.allow(admin, false, ".BedrockSteve", false).get("armed").getAsBoolean(), "on the list: it may be removed");
        assertTrue(ok(desk.allow(admin, false, ".BedrockSteve", true)));
        assertFalse(link.state().orElseThrow().allowed().stream().anyMatch(p -> p.name().equals(".BedrockSteve")));
        assertTrue(msg(desk.allow(admin, false, "ca49a807ba034ea8b454b380460cc095", false)).startsWith("Not a Minecraft name"), "no dashes: never matches");
        assertTrue(desk.allow(admin, false, "ca49a807-ba03-4ea8-b454-b380460cc095", false).get("armed").getAsBoolean(), "a dashed UUID");
        assertTrue(ok(desk.allow(admin, false, "ca49a807-ba03-4ea8-b454-b380460cc095", true)));
        assertFalse(link.state().orElseThrow().allowed().stream().anyMatch(p -> p.name().equals("bspadmin")));
        assertTrue(msg(desk.allow(admin, false, ".Other", false)).startsWith("Not a Minecraft name"), "not on the list: refused");
    }

    @Test
    void the_alert_pause_link_outlives_a_panel_restart_and_never_turns_a_pause_into_maintenance() {
        desk.maintenance(owner, "on", 0, true, false);
        desk.maintenance(owner, "on", 0, true, true);
        assertEquals(QuietTimes.Mode.MAINTENANCE, quiet.state().mode());
        assertTrue(quiet.state().by().endsWith(QuietTimes.ACCESS_MARK), "marked in the alerts' saved row");
        // a panel restart: new alerts read from the same database, a new desk
        QuietTimes again = new QuietTimes(clock::get, store, Letters.UK);
        AccessDesk after = new AccessDesk(link, () -> again, store, clock::get);
        assertTrue(after.alertsLinked(), "still linked after the restart");
        after.maintenance(owner, "off", 0, false, false);
        assertEquals(QuietTimes.Mode.ON, again.state().mode(), "and ended by network maintenance ending");
    }

    @Test
    void the_link_starts_only_from_on_and_ends_only_its_own() throws Exception {
        quiet.setMode("Ravenna", "ravenna@bsp.test", "PAUSED", true);
        assertEquals(0L, quiet.startForAccess("Mrgregles", "mrgregles@bsp.test"), "a pause is never turned into maintenance");
        assertEquals(QuietTimes.Mode.PAUSED, quiet.state().mode());
        assertFalse(quiet.endForAccess("Mrgregles", "mrgregles@bsp.test"), "nor ended");
        assertEquals(QuietTimes.Mode.PAUSED, quiet.state().mode());
        quiet.setMode("Ravenna", "ravenna@bsp.test", "ON", false);
        long since = quiet.startForAccess("A_sixteen_chars_", "x@bsp.test");
        assertTrue(since > 0L);
        assertTrue(quiet.state().by().length() <= 32, "fits the saved row's 32 characters");
        quiet.setMode("Ravenna", "ravenna@bsp.test", "MAINTENANCE", false); // 6 more hours by hand: still the same, still linked
        assertEquals(since, quiet.accessSince());
        assertTrue(quiet.endForAccess("Mrgregles", "mrgregles@bsp.test"));
        assertEquals(QuietTimes.Mode.ON, quiet.state().mode());
    }

    @Test
    void only_admins_and_owners_see_redis_own_words() {
        assertEquals("", desk.json(mod).get("keyError").getAsString());
        assertTrue(desk.json(admin).has("keyError"));
    }

    @Test
    void an_answer_lost_on_the_channel_is_read_from_the_key() {
        proxy.unheard("whitelist_on");
        desk.whitelist(owner, true, false);
        JsonObject on = desk.whitelist(owner, true, true);
        assertTrue(on.get("answered").getAsBoolean(), "found in the key before giving up: " + on);
        assertTrue(ok(on));
        assertTrue(link.state().orElseThrow().whitelist().on());
    }
}
