package com.mrgregles.bsp_staff_panel.alerts;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import com.mrgregles.bsp_staff_panel.store.PanelStore.AlertWindowRow;
import org.junit.jupiter.api.Test;

import java.time.LocalDateTime;
import java.time.ZonedDateTime;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.Executors;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Times without alerts (SU-179, D880 to D891): restart windows to the minute in UK time, past midnight, by weekday or
 * date; maintenance for 6 hours, again for 6 more, ending with an email; pause behind a confirm, with emails; open
 * alerts kept; the panel-cannot-hear alert off too; a server stopped on purpose before the panel started; the log;
 * the form's refusals; and the mail sender's words for an address the mail service has not allowed.
 */
class QuietTimesTest {
    static long uk(int y, int mo, int d, int h, int mi, int s) {
        return ZonedDateTime.of(LocalDateTime.of(y, mo, d, h, mi, s), Letters.UK).toInstant().toEpochMilli();
    }

    /** A rig with quiet times on its store, the clock set to a UK time. */
    static AlertsTest.Rig rig(long at) {
        AlertsTest.Rig r = new AlertsTest.Rig();
        r.clock.set(at);
        return r;
    }

    static QuietTimes quiet(AlertsTest.Rig r) {
        QuietTimes q = new QuietTimes(r.clock::get, r.store, Letters.UK);
        r.watch.quiet(q);
        return q;
    }

    static JsonObject window(String from, String to, String... servers) {
        JsonObject b = new JsonObject();
        JsonArray sv = new JsonArray();
        for (String s : servers) {
            sv.add(s);
        }
        b.add("servers", sv);
        b.addProperty("all", servers.length == 0);
        JsonArray days = new JsonArray();
        for (String d : new String[]{"Mon", "Tue", "Wed", "Thu", "Fri", "Sat", "Sun"}) {
            days.add(d);
        }
        b.add("days", days);
        b.addProperty("from", from);
        b.addProperty("to", to);
        b.addProperty("note", "Daily restart");
        return b;
    }

    // ------------------------------------------------------------------ restart windows (D881, D882)

    @Test
    void inside_its_window_a_server_is_not_checked_and_gets_a_grey_row_without_an_email() throws Exception {
        AlertsTest.Rig r = rig(uk(2026, 11, 26, 5, 59, 50));
        QuietTimes q = quiet(r);
        q.saveWindow("Mrgregles", "owner@bsp.test", window("06:00", "06:10", "BSP-Spawn"));
        r.heard("BSP-Spawn");
        r.heard("BSP-Boulderbrook");
        r.run(5 * 60_000, "BSP-Boulderbrook"); // 06:04:50: Spawn quiet since 05:59:50
        assertTrue(r.knocked.isEmpty(), "not checked inside its window");
        assertTrue(r.letters.isEmpty());
        ServerWatch.Alert grey = r.alerts().get(0);
        assertEquals(ServerWatch.Kind.WINDOW, grey.kind);
        assertEquals("no email: inside its restart window", grey.emailNote);
        assertEquals("WINDOW", r.watch.json(false).getAsJsonObject("servers").getAsJsonObject("BSP-Spawn").get("state").getAsString());
        assertEquals(0, r.watch.json(false).getAsJsonArray("open").size(), "a grey row is not an open alert (no red strip)");
        r.heard("BSP-Spawn");
        assertFalse(grey.open());
        assertTrue(grey.backMs > 0);
        r.run(10 * 60_000, "BSP-Spawn", "BSP-Boulderbrook");
        assertTrue(r.letters.isEmpty(), "back inside its window: no email at all");
    }

    @Test
    void still_down_when_its_window_ends_it_is_checked_and_alerted_for() throws Exception {
        AlertsTest.Rig r = rig(uk(2026, 11, 26, 5, 59, 50));
        QuietTimes q = quiet(r);
        q.saveWindow("Mrgregles", "owner@bsp.test", window("06:00", "06:10", "BSP-Spawn"));
        r.heard("BSP-Spawn");
        r.heard("BSP-Boulderbrook");
        r.run(610_000 - 2_000, "BSP-Boulderbrook"); // 06:09:58
        assertTrue(r.letters.isEmpty());
        r.run(2_000, "BSP-Boulderbrook"); // 06:10:00, the window's end
        assertTrue(r.alerts().get(0).note.contains("still down when its window ended"), r.alerts().get(0).note);
        assertFalse(r.alerts().get(0).open());
        r.run(62_000, "BSP-Boulderbrook");
        assertEquals("BSP-Spawn has crashed", r.subjects(), "checks start at the window's end, an alert about a minute later");
        assertEquals(uk(2026, 11, 26, 5, 59, 50), r.alerts().get(1).since, "dated from when it was last heard");
    }

    @Test
    void a_window_may_run_past_midnight_and_be_on_some_days_or_one_date() throws Exception {
        AlertsTest.Rig r = rig(uk(2026, 11, 26, 12, 0, 0));
        QuietTimes q = quiet(r);
        q.saveWindow("A", "a@bsp.test", window("23:50", "00:20", "BSP-A"));
        assertEquals(uk(2026, 11, 27, 0, 20, 0), q.windowEnd("BSP-A", uk(2026, 11, 26, 23, 55, 0)));
        assertEquals(uk(2026, 11, 27, 0, 20, 0), q.windowEnd("bsp-a", uk(2026, 11, 27, 0, 10, 0)), "any case");
        assertEquals(0, q.windowEnd("BSP-A", uk(2026, 11, 27, 0, 20, 0)), "the end minute is outside");
        assertEquals(0, q.windowEnd("BSP-B", uk(2026, 11, 26, 23, 55, 0)), "another server");
        JsonObject sundays = window("03:30", "04:15", "BSP-Moongrove");
        JsonArray sun = new JsonArray();
        sun.add("Sun");
        sundays.add("days", sun);
        q.saveWindow("A", "a@bsp.test", sundays);
        assertEquals(0, q.windowEnd("BSP-Moongrove", uk(2026, 11, 26, 3, 40, 0)), "a Thursday");
        assertTrue(q.windowEnd("BSP-Moongrove", uk(2026, 11, 29, 3, 40, 0)) > 0, "a Sunday");
        JsonObject once = window("13:00", "14:00");
        once.addProperty("date", "2026-11-26");
        q.saveWindow("A", "a@bsp.test", once);
        assertEquals(uk(2026, 11, 26, 14, 0, 0), q.windowEnd("BSP-Anything", uk(2026, 11, 26, 13, 33, 0)), "all servers, that date only");
        assertEquals(0, q.windowEnd("BSP-Anything", uk(2026, 12, 3, 13, 33, 0)));
    }

    @Test
    void a_one_date_window_is_removed_once_its_date_has_passed() throws Exception {
        AlertsTest.Rig r = rig(uk(2026, 11, 26, 12, 0, 0));
        QuietTimes q = quiet(r);
        JsonObject once = window("23:30", "00:30");
        once.addProperty("date", "2026-11-26");
        q.saveWindow("A", "a@bsp.test", once);
        r.clock.set(uk(2026, 11, 27, 9, 0, 0));
        q.saveWindow("A", "a@bsp.test", window("06:00", "06:10"));
        assertEquals(2, r.store.alertWindows().size(), "the night after its date still counts (past midnight)");
        r.clock.set(uk(2026, 11, 28, 9, 0, 0));
        q.saveWindow("A", "a@bsp.test", window("12:00", "12:10"));
        assertEquals(2, r.store.alertWindows().size(), "gone once its date has passed, so it never fills the 50 (audit)");
        assertTrue(r.store.log(0, 50).stream().anyMatch(l -> l.what().endsWith("its date has passed")));
    }

    @Test
    void the_form_s_refusals() throws Exception {
        AlertsTest.Rig r = rig(uk(2026, 11, 26, 12, 0, 0));
        QuietTimes q = quiet(r);
        assertEquals("From and to are the same time.", assertThrows(QuietTimes.Refused.class, () -> q.saveWindow("A", "a", window("06:00", "06:00", "BSP-A"))).getMessage());
        JsonObject none = window("06:00", "06:10");
        none.addProperty("all", false);
        assertEquals("Choose All servers or at least one server.", assertThrows(QuietTimes.Refused.class, () -> q.saveWindow("A", "a", none)).getMessage());
        JsonObject noDays = window("06:00", "06:10", "BSP-A");
        noDays.add("days", new JsonArray());
        assertEquals("Choose Every day, some days, or One date.", assertThrows(QuietTimes.Refused.class, () -> q.saveWindow("A", "a", noDays)).getMessage());
        JsonObject past = window("06:00", "06:10", "BSP-A");
        past.addProperty("date", "2026-11-25");
        assertEquals("That date has passed.", assertThrows(QuietTimes.Refused.class, () -> q.saveWindow("A", "a", past)).getMessage());
        assertEquals("From and to are times, like 06:00.", assertThrows(QuietTimes.Refused.class, () -> q.saveWindow("A", "a", window("24:00", "06:10", "BSP-A"))).getMessage());
        assertEquals("A server's name is not one the panel knows.", assertThrows(QuietTimes.Refused.class, () -> q.saveWindow("A", "a", window("06:00", "06:10", "bad name"))).getMessage());
        long id = q.saveWindow("A", "a@bsp.test", window("06:00", "06:10", "BSP-A"));
        JsonObject change = window("06:00", "06:15", "BSP-A");
        change.addProperty("id", String.valueOf(id));
        q.saveWindow("A", "a@bsp.test", change);
        assertEquals("06:15", q.json(r.clock.get()).getAsJsonArray("windows").get(0).getAsJsonObject().get("to").getAsString());
        q.removeWindow("a@bsp.test", String.valueOf(id));
        assertEquals("That window was removed meanwhile.", assertThrows(QuietTimes.Refused.class, () -> q.removeWindow("a", String.valueOf(id))).getMessage());
        List<String> log = r.store.log(0, 50).stream().map(l -> l.what()).toList();
        assertTrue(log.contains("added restart window BSP-A, every day 06:00 to 06:10"), log.toString());
        assertTrue(log.contains("changed restart window BSP-A, every day 06:00 to 06:15"), log.toString());
        assertTrue(log.contains("removed restart window BSP-A, every day 06:00 to 06:15"), log.toString());
    }

    // ------------------------------------------------------------------ maintenance (D885, D886)

    @Test
    void maintenance_stops_every_alert_for_six_hours_then_says_so_and_checks_again() throws Exception {
        AlertsTest.Rig r = rig(uk(2026, 11, 26, 14, 2, 0));
        QuietTimes q = quiet(r);
        r.heard("BSP-Frostwarf");
        r.heard("BSP-Boulderbrook");
        q.setMode("Rook", "rook@bsp.test", "MAINTENANCE", false);
        r.run(6 * 3_600_000L - 60_000, 60_000, "BSP-Boulderbrook");
        assertTrue(r.letters.isEmpty(), "nothing for six hours: " + r.subjects());
        assertTrue(r.knocked.isEmpty());
        r.run(60_000, 60_000, "BSP-Boulderbrook");
        assertEquals("Server alerts are back on after 6 hours of maintenance", r.letters.get(0).subject());
        assertTrue(r.letters.get(0).body().contains("turned on by Rook at 14:02:00"), r.letters.get(0).body());
        assertEquals(QuietTimes.Mode.ON, q.state().mode());
        r.run(62_000, "BSP-Boulderbrook");
        assertEquals("BSP-Frostwarf has crashed", r.letters.get(1).subject(), "a server still down is checked at once");
        assertTrue(r.store.log(0, 50).stream().anyMatch(l -> l.what().startsWith("maintenance mode ended by itself")));
    }

    @Test
    void maintenance_running_out_is_emailed_even_when_a_page_noticed_it_first() throws Exception {
        AlertsTest.Rig r = rig(uk(2026, 11, 26, 14, 0, 0));
        QuietTimes q = quiet(r);
        r.heard("BSP-A");
        r.heard("BSP-B");
        q.setMode("Rook", "rook@bsp.test", "MAINTENANCE", false);
        r.clock.addAndGet(6 * 3_600_000L + 1_000);
        q.json(r.clock.get()); // a page's read of /api/alerts, before the watch's next tick (audit)
        r.run(2_000, "BSP-A", "BSP-B");
        assertEquals("Server alerts are back on after 6 hours of maintenance", r.subjects());
    }

    @Test
    void an_alert_waiting_for_its_email_when_alerts_go_off_is_checked_again_once_they_are_on() throws Exception {
        AlertsTest.Rig r = rig(uk(2026, 11, 26, 14, 0, 0));
        QuietTimes q = quiet(r);
        for (String n : List.of("BSP-A", "BSP-B", "BSP-C")) {
            r.heard(n);
        }
        r.run(30_000, "BSP-B", "BSP-C"); // BSP-A quiet first
        r.run(56_000, "BSP-C"); // BSP-B quiet 30 s later: BSP-A decided, waiting to be grouped with it
        ServerWatch.Alert a = r.alerts().stream().filter(x -> x.server.equals("BSP-A")).findFirst().orElse(null);
        assertTrue(a != null && a.open() && r.letters.isEmpty(), "BSP-A decided, its email waiting: " + r.alerts().size() + " " + r.subjects());
        q.setMode("Rook", "rook@bsp.test", "MAINTENANCE", false);
        r.run(4_000, "BSP-C");
        assertFalse(a.open(), "ended, not left open without an email (audit)");
        q.setMode("Rook", "rook@bsp.test", "ON", false);
        r.run(90_000, "BSP-C");
        assertTrue(r.subjects().contains("BSP-A"), "checked again and emailed once alerts are on: " + r.subjects());
    }

    @Test
    void maintenance_pressed_again_gives_six_more_hours() throws Exception {
        AlertsTest.Rig r = rig(uk(2026, 11, 26, 14, 0, 0));
        QuietTimes q = quiet(r);
        q.setMode("Rook", "rook@bsp.test", "MAINTENANCE", false);
        r.clock.addAndGet(5 * 3_600_000L);
        q.setMode("Kip", "kip@bsp.test", "MAINTENANCE", false);
        assertEquals(uk(2026, 11, 27, 1, 0, 0), q.state().until(), "6 hours from the second press");
        assertEquals("Rook", q.state().by(), "who turned it on stays");
        assertTrue(q.off(uk(2026, 11, 27, 0, 59, 0)));
        q.setMode("Kip", "kip@bsp.test", "ON", false);
        assertFalse(q.off(r.clock.get()));
        assertEquals("Alerts are already on.", assertThrows(QuietTimes.Refused.class, () -> q.setMode("Kip", "k", "ON", false)).getMessage());
    }

    // ------------------------------------------------------------------ pause (D887, D888) and open alerts (D883)

    @Test
    void pausing_needs_the_confirm_holds_until_resumed_and_says_so_by_email() throws Exception {
        AlertsTest.Rig r = rig(uk(2026, 11, 27, 18, 40, 0));
        QuietTimes q = quiet(r);
        List<String> mailed = new CopyOnWriteArrayList<>();
        AlertSettings s = AlertSettings.from(Map.of("SMTP_HOST", "h.test", "SMTP_USER", "alerts@bsp.test", "SMTP_PASSWORD", "k", "ALERT_EMAIL_TO", "o@bsp.test"));
        MailQueue mail = new MailQueue(s, (subject, body, date) -> mailed.add(subject + " | " + body), Executors.newSingleThreadScheduledExecutor(), new long[0], r.clock::get);
        Alerts al = Alerts.of(s, r.watch, mail, new Letters("https://staff.test")).withQuiet(q);
        assertFalse(al.setMode("Mrgregles", "o@bsp.test", "PAUSED", false).get("ok").getAsBoolean(), "not without the confirm");
        assertTrue(al.setMode("Mrgregles", "o@bsp.test", "PAUSED", true).get("ok").getAsBoolean());
        for (String n : List.of("BSP-A", "BSP-B", "BSP-C")) {
            r.heard(n);
        }
        r.run(48 * 3_600_000L, 60_000);
        assertTrue(r.letters.isEmpty(), "two days paused: no alert, not even the panel-cannot-hear one: " + r.subjects());
        assertTrue(q.off(r.clock.get()), "no time limit");
        assertTrue(al.setMode("Rook", "rook@bsp.test", "ON", false).get("ok").getAsBoolean());
        long until = System.currentTimeMillis() + 5000;
        while (mailed.size() < 2 && System.currentTimeMillis() < until) {
            Thread.onSpinWait();
        }
        assertEquals(2, mailed.size(), mailed.toString());
        assertTrue(mailed.get(0).startsWith("Server alerts paused by Mrgregles | "), mailed.get(0));
        assertTrue(mailed.get(1).startsWith("Server alerts are back on | ") && mailed.get(1).contains("by Rook, after 48 hours"), mailed.get(1));
        List<String> log = r.store.log(0, 50).stream().map(l -> l.what()).toList();
        assertTrue(log.contains("paused server alerts") && log.contains("resumed server alerts"), log.toString());
        mail.close();
    }

    @Test
    void an_alert_open_when_alerts_go_off_stays_open_and_still_sends_its_back_email() throws Exception {
        AlertsTest.Rig r = rig(uk(2026, 11, 26, 14, 0, 0));
        QuietTimes q = quiet(r);
        r.heard("BSP-Frostwarf");
        r.heard("BSP-Boulderbrook");
        r.run(80_000, "BSP-Boulderbrook");
        assertEquals("BSP-Frostwarf has crashed", r.subjects());
        q.setMode("Rook", "rook@bsp.test", "MAINTENANCE", false);
        r.run(60_000, "BSP-Boulderbrook");
        assertTrue(r.alerts().get(0).open());
        r.heard("BSP-Frostwarf");
        assertEquals("BSP-Frostwarf has crashed | BSP-Frostwarf is back after 2 minutes", r.subjects());
    }

    @Test
    void a_pause_survives_the_panel_restarting() throws Exception {
        AlertsTest.Rig r = rig(uk(2026, 11, 26, 14, 0, 0));
        quiet(r).setMode("Mrgregles", "o@bsp.test", "PAUSED", true);
        QuietTimes again = new QuietTimes(r.clock::get, r.store, Letters.UK);
        assertEquals(QuietTimes.Mode.PAUSED, again.state().mode());
        assertEquals("Mrgregles", again.state().by());
    }

    // ------------------------------------------------------------------ the panel's start (D891)

    @Test
    void a_server_stopped_on_purpose_before_the_panel_started_raises_nothing() {
        AlertsTest.Rig r = rig(uk(2026, 11, 26, 14, 0, 0));
        long now = r.clock.get();
        r.watch.seed("BSP-Old", now - 3_600_000L, AlertsTest.snap("BSP-Old", 0, 0, AlertsTest.ADDR, true, now - 3_600_000L));
        r.watch.seed("BSP-Restarting", now - 120_000L, AlertsTest.snap("BSP-Restarting", 0, 0, AlertsTest.ADDR, true, now - 120_000L));
        assertEquals(1, r.watch.json(true).get("watched").getAsInt(), "the one stopped an hour ago is not watched");
        r.run(600_000);
        assertEquals("BSP-Restarting is not back after its restart", r.subjects(), "a restart under way when the panel started is still followed");
    }

    // ------------------------------------------------------------------ the mail sender's words

    @Test
    void an_address_the_mail_service_has_not_allowed_says_so() throws Exception {
        try (AlertsTest.FakeSmtp f = new AlertsTest.FakeSmtp(false, "525 5.7.1 Unauthorized IP address")) {
            Smtp smtp = new Smtp(AlertSettings.from(f.env()), javax.net.SocketFactory.getDefault(), null, true, 5_000);
            Smtp.Failed e = assertThrows(Smtp.Failed.class, () -> smtp.send("x", "y", ZonedDateTime.now(Letters.UK)));
            assertTrue(e.getMessage().contains("refused this server's internet address") && e.getMessage().contains("Authorised IPs"), e.getMessage());
            assertFalse(e.getMessage().contains("SMTP_PASSWORD"), "not a wrong password: " + e.getMessage());
        }
    }

    @Test
    void the_windows_and_mode_reach_the_page() throws Exception {
        AlertsTest.Rig r = rig(uk(2026, 11, 26, 6, 5, 0));
        QuietTimes q = quiet(r);
        q.saveWindow("Mrgregles", "o@bsp.test", window("06:00", "06:10"));
        JsonObject j = q.json(r.clock.get());
        JsonObject w = j.getAsJsonArray("windows").get(0).getAsJsonObject();
        assertEquals(0, w.getAsJsonArray("servers").size(), "all servers");
        assertEquals(7, w.getAsJsonArray("days").size());
        assertEquals(uk(2026, 11, 26, 6, 10, 0), w.get("openUntil").getAsLong(), "open now");
        assertEquals("ON", j.getAsJsonObject("mode").get("mode").getAsString());
        assertEquals("Thu", q.today(r.clock.get()));
        String before = r.watch.signature();
        q.setMode("Mrgregles", "o@bsp.test", "MAINTENANCE", false);
        assertFalse(before.equals(r.watch.signature()), "the pages hear of it");
        assertEquals("all servers, every day 06:00 to 06:10", QuietTimes.describe(new AlertWindowRow(1, "", 127, "", 360, 370, "", "", 0)));
    }

    // ------------------------------------------------------------------ the MODS tab's per-server pause (SU-250b, D1057, D1060)

    @Test
    void a_server_in_mods_maintenance_is_not_alerted_for_and_the_rest_are() throws Exception {
        AlertsTest.Rig r = rig(uk(2026, 12, 17, 14, 0, 0));
        QuietTimes q = quiet(r);
        r.heard("BSP-Spawn");
        r.heard("BSP-Boulderbrook");
        r.heard("BSP-Frostwarf");
        q.pauseForMods("BSP-Spawn", r.clock.get());
        q.pauseForMods("bsp-frostwarf", r.clock.get());
        assertEquals(QuietTimes.MODS_OPEN, q.windowEnd("bsp-spawn", r.clock.get()), "any case");
        assertEquals(r.clock.get(), q.modsSince("BSP-Spawn"));
        r.run(10 * 60_000, "BSP-Boulderbrook", "BSP-Frostwarf"); // Spawn stopped for 10 minutes
        assertTrue(r.letters.isEmpty(), "no email for a server in MODS maintenance");
        assertTrue(r.knocked.isEmpty(), "not even checked");
        assertEquals("no email: in maintenance (MODS)", r.alerts().get(0).emailNote);
        com.google.gson.JsonObject states = r.watch.json(true).getAsJsonObject("servers");
        assertEquals("MODS", states.getAsJsonObject("BSP-Spawn").get("state").getAsString());
        assertTrue(states.getAsJsonObject("BSP-Spawn").get("down").getAsBoolean());
        assertEquals(QuietTimes.Mode.ON, q.state().mode(), "the network-wide mode is unchanged");

        q.resumeForMods("BSP-Spawn"); // not heard within 15 minutes of its start: alerts back on (D1060)
        r.run(2_000, "BSP-Boulderbrook", "BSP-Frostwarf");
        assertTrue(r.alerts().get(0).note.contains("still down when its window ended"), r.alerts().get(0).note);
        r.run(62_000, "BSP-Boulderbrook", "BSP-Frostwarf");
        assertEquals("BSP-Spawn has crashed", r.subjects(), "the normal checks and alert follow");
        assertEquals(0, q.modsSince("BSP-Spawn"));
        assertTrue(q.modsSince("BSP-Frostwarf") > 0, "the other server stays paused until its own end");
    }
}
