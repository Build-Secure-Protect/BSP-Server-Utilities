package com.mrgregles.bsp_staff_panel;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import com.mrgregles.bsp_staff_panel.alerts.ServerWatch;
import com.mrgregles.bsp_staff_panel.store.PanelStore.AlertRow;

import java.util.List;

/**
 * The demo's server alerts (SU-168): SafeRoom (off in the demo) last heard a minute ago with the demo panel's own port as
 * its address, so it is checked and called frozen soon after the start; Lumen said it was stopping a minute ago and
 * never comes back (a planned restart, then NOT BACK); a few ended alerts for RECENT ALERTS. Made up, nothing is emailed.
 */
final class DemoAlerts {
    private DemoAlerts() {
    }

    static void fill(com.mrgregles.bsp_staff_panel.alerts.Alerts alerts, int panelPort) {
        ServerWatch watch = alerts.watch();
        long now = System.currentTimeMillis();
        windows(alerts.quiet(), now); // SU-180: restart windows, one of them open now for Frostwarf
        watch.seed("SafeRoom", now - 50_000L, snapshot("SafeRoom", now - 50_000L, "127.0.0.1:" + panelPort, false, 3, 48.2));
        watch.heard("Lumen", now - 60_000L, snapshot("Lumen", now - 60_000L, "127.0.0.1:1", false, 6, 21.0));
        watch.heard("Lumen", now - 59_000L, snapshot("Lumen", now - 59_000L, "127.0.0.1:1", true, 0, 0));
        long day = 86_400_000L;
        watch.restore(List.of(
                row(1, "Lumen", "NOT_BACK", now - day + 1_000, "CLOSED", 6, 20.4, now - day + 301_000, "", now - day + 421_000),
                row(2, "Moongrove", "CRASHED", now - 3 * day, "CLOSED", 2, 18.4, now - 3 * day + 81_000, "", now - 3 * day + 180_000),
                row(3, "Moongrove", "CRASHED", now - 3 * day - 1_380_000, "CLOSED", 3, 19.1, 0,
                        "email failed: the mail server refused the sign-in (535 5.7.8 Username and Password not accepted): check SMTP_USER and SMTP_PASSWORD", now - 3 * day - 1_260_000)));
    }

    private static void windows(com.mrgregles.bsp_staff_panel.alerts.QuietTimes q, long now) {
        if (q == null) {
            return;
        }
        java.time.ZonedDateTime uk = java.time.Instant.ofEpochMilli(now).atZone(com.mrgregles.bsp_staff_panel.alerts.Letters.UK);
        java.time.format.DateTimeFormatter hm = java.time.format.DateTimeFormatter.ofPattern("HH:mm");
        try {
            q.saveWindow("Mrgregles", "demo", window(new String[]{"BSP-Spawn"}, true, "", "06:00", "06:10", "Daily restart"));
            q.saveWindow("Mrgregles", "demo", window(new String[0], true, "", "12:00", "12:08", "Daily restart"));
            q.saveWindow("Rook", "demo", window(new String[]{"Frostwarf"}, false, uk.toLocalDate().toString(), hm.format(uk.minusMinutes(10)), hm.format(uk.plusMinutes(30)), "Modpack update"));
        } catch (com.mrgregles.bsp_staff_panel.alerts.QuietTimes.Refused r) {
            System.err.println("DEMO: a restart window was refused: " + r.getMessage());
        }
    }

    private static JsonObject window(String[] servers, boolean everyDay, String date, String from, String to, String note) {
        JsonObject b = new JsonObject();
        JsonArray sv = new JsonArray();
        for (String s : servers) {
            sv.add(s);
        }
        b.add("servers", sv);
        b.addProperty("all", servers.length == 0);
        JsonArray days = new JsonArray();
        if (everyDay) {
            for (String d : new String[]{"Mon", "Tue", "Wed", "Thu", "Fri", "Sat", "Sun"}) {
                days.add(d);
            }
        }
        b.add("days", days);
        b.addProperty("date", date);
        b.addProperty("from", from);
        b.addProperty("to", to);
        b.addProperty("note", note);
        return b;
    }

    private static AlertRow row(long id, String server, String kind, long since, String port, int players, double mspt, long emailed, String note, long back) {
        return new AlertRow(id, server, kind, since, since + 80_000, since, port, "", players, mspt, "", emailed, note, back, emailed > 0 ? back : 0, back, "");
    }

    private static JsonObject snapshot(String server, long at, String addr, boolean stopping, int players, double mspt) {
        JsonObject o = new JsonObject();
        o.addProperty("v", 1);
        o.addProperty("server", server);
        o.addProperty("at", at);
        o.addProperty("mspt", mspt);
        o.addProperty("addr", addr);
        JsonArray ps = new JsonArray();
        for (int i = 0; i < players; i++) {
            ps.add(new JsonObject());
        }
        o.add("players", ps);
        if (stopping) {
            o.addProperty("stopping", true);
        }
        return o;
    }
}
