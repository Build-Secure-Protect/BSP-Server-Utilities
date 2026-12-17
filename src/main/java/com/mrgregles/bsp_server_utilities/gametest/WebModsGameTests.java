package com.mrgregles.bsp_server_utilities.gametest;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.mrgregles.bsp_server_utilities.BSPServerUtilities;
import com.mrgregles.bsp_server_utilities.log.ActionLog;
import com.mrgregles.bsp_server_utilities.log.LogEntry;
import com.mrgregles.bsp_server_utilities.storage.MemoryBackend;
import com.mrgregles.bsp_server_utilities.storage.Storage;
import com.mrgregles.bsp_server_utilities.storage.StorageBackend;
import com.mrgregles.bsp_server_utilities.web.WebActions;
import com.mrgregles.bsp_server_utilities.web.WebAgent;
import com.mrgregles.bsp_server_utilities.web.WebMaintenance;
import com.mrgregles.bsp_server_utilities.web.WebMods;
import com.mrgregles.bsp_server_utilities.web.WebSnapshot;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.server.MinecraftServer;
import net.minecraftforge.gametest.GameTestHolder;
import net.minecraftforge.gametest.PrefixGameTestTemplate;

import java.net.URI;
import java.nio.file.FileSystem;
import java.nio.file.FileSystems;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicLong;

/**
 * The MODS tab, the game server's side (SU-246; D1043, D1044, D1048, D1055, D1062, D1063): the mod list keeps only jars
 * directly in {@code mods}; it is written at start as this server's signed row in {@code web_mods} with Pterodactyl's id,
 * and the snapshot says so; the maintenance countdown is for Owners only, one at a time, shows its titles at 60, 30 and 5
 * to 1 seconds, can be cancelled, and is in the Action Log as "Mods".
 */
@GameTestHolder(BSPServerUtilities.MODID)
@PrefixGameTestTemplate(false)
public class WebModsGameTests {
    private static final String EMPTY = SetupGameTests.EMPTY;
    private static final byte[] KEY = new byte[32];
    private static final String BY = "Mods_Ana";
    private static final String PTERO = "1A2B3C4D-0000-4000-8000-00000000BEEF";

    static {
        for (int i = 0; i < 32; i++) {
            KEY[i] = (byte) (i + 11);
        }
    }

    private static String action(String rank, String id, long at, String action) {
        return WebActions.sign(KEY, "{\"v\":1,\"id\":\"" + id + "\",\"at\":" + at + ",\"by\":\"" + BY + "\",\"rank\":\"" + rank + "\",\"server\":\"" + Storage.currentServerId()
                + "\",\"action\":\"" + action + "\"}");
    }

    private static String marker() {
        return Integer.toHexString(new java.util.Random().nextInt());
    }

    private static List<WebMods.Mod> mods(String... idVersion) {
        List<WebMods.Mod> out = new ArrayList<>();
        for (int i = 0; i + 1 < idVersion.length; i += 2) {
            out.add(new WebMods.Mod(idVersion[i], idVersion[i + 1]));
        }
        return out;
    }

    /** A folder like a server's: jars in mods, one in a folder below, a text file, a jar elsewhere and one inside another jar. */
    private static List<WebMods.Found> folder(Path root) throws Exception {
        Path mods = Files.createDirectories(root.resolve("mods"));
        Files.write(mods.resolve("create-1.20.1-0.5.1.f.jar"), new byte[1234]);
        Files.write(mods.resolve("Spark-Forge.JAR"), new byte[77]);
        Files.createDirectories(mods.resolve("1.20.1"));
        Files.write(mods.resolve("1.20.1").resolve("deeper.jar"), new byte[5]);
        Files.write(mods.resolve("notes.txt"), new byte[3]);
        Files.createDirectories(root.resolve("libraries"));
        Files.write(root.resolve("libraries").resolve("library.jar"), new byte[9]);
        Path outer = mods.resolve("bundle.jar");
        try (FileSystem zip = FileSystems.newFileSystem(URI.create("jar:" + outer.toUri()), Map.of("create", "true"))) {
            Files.createDirectories(zip.getPath("META-INF", "jarjar"));
            Files.write(zip.getPath("META-INF", "jarjar", "inner.jar"), new byte[4]);
        }
        List<WebMods.Found> found = new ArrayList<>();
        found.add(new WebMods.Found(mods.resolve("create-1.20.1-0.5.1.f.jar"), mods("create", "0.5.1.f")));
        found.add(new WebMods.Found(mods.resolve("Spark-Forge.JAR"), mods("spark", "1.10.53")));
        found.add(new WebMods.Found(mods.resolve("1.20.1").resolve("deeper.jar"), mods("deeper", "1.0")));
        found.add(new WebMods.Found(mods.resolve("notes.txt"), mods("notes", "1.0")));
        found.add(new WebMods.Found(root.resolve("libraries").resolve("library.jar"), mods("library", "1.0")));
        found.add(new WebMods.Found(mods.resolve("bundle.jar"), mods("bundle", "2.0", "bundle_api", "2.0")));
        FileSystem inner = FileSystems.newFileSystem(outer);
        found.add(new WebMods.Found(inner.getPath("META-INF", "jarjar", "inner.jar"), mods("inner", "1.0")));
        inner.close(); // the path keeps its file system's identity, which is all the test needs
        found.add(new WebMods.Found(mods.resolve("..").resolve("mods").resolve("create-1.20.1-0.5.1.f.jar").resolve("..").resolve("..").resolve("mods-old.jar"), mods("old", "1")));
        return found;
    }

    @GameTest(template = EMPTY)
    public void the_mod_list_keeps_only_jars_directly_in_mods(GameTestHelper h) throws Exception {
        Path root = Files.createTempDirectory("su-mods");
        List<WebMods.Jar> jars = WebMods.topLevel(folder(root), root.resolve("mods"));
        List<String> names = jars.stream().map(WebMods.Jar::file).toList();
        h.assertTrue(names.equals(List.of("Spark-Forge.JAR", "bundle.jar", "create-1.20.1-0.5.1.f.jar")),
                "top-level jars only, any case, sorted: no folder below, no text file, no jar elsewhere, nothing inside a jar: " + names);
        WebMods.Jar create = jars.get(2);
        h.assertTrue(create.size() == 1234 && create.modifiedMs() > 0 && create.mods().equals(mods("create", "0.5.1.f")), "its size, time and mods: " + create);
        h.assertTrue(jars.get(1).mods().size() == 2, "a jar with two mods keeps both ids (D1053): " + jars.get(1));
        h.assertTrue(WebMods.topLevel(List.of(), root.resolve("mods")).isEmpty(), "nothing loaded: an empty list, no error");
        h.assertTrue(WebMods.pteroId(PTERO).equals(PTERO.toLowerCase(java.util.Locale.ROOT)) && WebMods.pteroId(" " + PTERO + " ").equals(PTERO.toLowerCase(java.util.Locale.ROOT)),
                "Pterodactyl's id, as one form");
        h.assertTrue(WebMods.pteroId(null).isEmpty() && WebMods.pteroId("").isEmpty() && WebMods.pteroId("not-a-uuid").isEmpty() && WebMods.pteroId(PTERO + "x").isEmpty(),
                "outside Pterodactyl, or anything else: empty");
        h.succeed();
    }

    @GameTest(template = EMPTY)
    public void the_list_is_written_at_start_signed_with_pterodactyl_s_id(GameTestHelper h) throws Exception {
        MinecraftServer server = h.getLevel().getServer();
        Path root = Files.createTempDirectory("su-mods");
        List<WebMods.Found> found = folder(root);
        MemoryBackend db = new MemoryBackend();
        Storage alpha = Storage.startWith(server, db, "alpha");
        alpha.drain();
        try {
            Storage.useForTests(alpha);
            WebMods.useForTests(() -> found, root.resolve("mods"), PTERO, () -> 1_700_000_000_000L);
            WebActions.useForTests(KEY, null, null);

            WebAgent.useForTests(false, null, null);
            WebMods.onServerStarted(server);
            alpha.drain();
            h.assertTrue(db.loadWebMods().isEmpty() && !WebMods.written(), "the panel off here: nothing written");

            WebAgent.useForTests(true, null, null);
            WebActions.useForTests(null, null, null);
            WebMods.onServerStarted(server);
            alpha.drain();
            h.assertTrue(db.loadWebMods().isEmpty() && !WebMods.written(), "no action key: nothing written (the panel would drop an unsigned row)");

            WebActions.useForTests(KEY, null, null);
            WebMods.onServerStarted(server);
            alpha.drain();
            List<StorageBackend.WebMods> rows = db.loadWebMods();
            h.assertTrue(rows.size() == 1 && rows.get(0).server().equals("alpha") && rows.get(0).atMs() == 1_700_000_000_000L
                    && rows.get(0).ptero().equals(PTERO.toLowerCase(java.util.Locale.ROOT)), "one row for this server, at start, with Pterodactyl's id: " + rows);
            String signed = rows.get(0).mods();
            String text = signed.substring(signed.indexOf('.') + 1);
            h.assertTrue(signed.equals(WebActions.signText(KEY, text)), "signed as the snapshots are");
            JsonObject o = JsonParser.parseString(text).getAsJsonObject();
            JsonArray jars = o.getAsJsonArray("jars");
            h.assertTrue(o.get("v").getAsInt() == 1 && o.get("server").getAsString().equals("alpha") && o.get("ptero").getAsString().equals(PTERO.toLowerCase(java.util.Locale.ROOT))
                    && jars.size() == 3, "the contract's fields: " + o.keySet() + " " + jars.size());
            JsonObject spark = jars.get(0).getAsJsonObject();
            h.assertTrue(spark.get("file").getAsString().equals("Spark-Forge.JAR") && spark.get("size").getAsLong() == 77 && spark.get("modified").getAsLong() > 0
                    && spark.getAsJsonArray("mods").get(0).getAsJsonObject().get("id").getAsString().equals("spark")
                    && spark.getAsJsonArray("mods").get(0).getAsJsonObject().get("version").getAsString().equals("1.10.53"), "a jar as the panel reads it: " + spark);
            h.assertTrue(WebMods.written(), "written");
            JsonObject snap = WebSnapshot.build(server, Storage.currentServerId(), List.of(), 1L);
            h.assertTrue(snap.get("modList").getAsBoolean(), "and the snapshot says this start's list is there");

            WebMods.useForTests(() -> List.of(), null, "", () -> 1_700_000_100_000L);
            WebMods.onServerStarted(server);
            alpha.drain();
            rows = db.loadWebMods();
            h.assertTrue(rows.size() == 1 && rows.get(0).atMs() == 1_700_000_100_000L && rows.get(0).ptero().isEmpty(),
                    "the next start replaces the row; outside Pterodactyl its id is empty: " + rows);
        } finally {
            WebMods.useReal();
            WebActions.useReal();
            WebAgent.useReal();
            Storage.useForTests(null);
            alpha.close();
        }
        h.succeed();
    }

    private static void zip(Path at, String... entries) throws Exception {
        try (FileSystem z = FileSystems.newFileSystem(URI.create("jar:" + at.toUri()), Map.of("create", "true"))) {
            for (String e : entries) {
                Path p = z.getPath(e);
                if (p.getParent() != null) {
                    Files.createDirectories(p.getParent());
                }
                Files.write(p, new byte[2]);
            }
        }
    }

    @GameTest(template = EMPTY)
    public void libraries_are_listed_a_renamed_server_s_row_goes_and_a_failed_write_is_retried(GameTestHelper h) throws Exception {
        MinecraftServer server = h.getLevel().getServer();
        Path mods = Files.createDirectories(Files.createTempDirectory("su-mods").resolve("mods"));
        zip(mods.resolve("create.jar"), "META-INF/mods.toml");
        zip(mods.resolve("kotlin-lib.jar"), "kotlin/Unit.class");
        zip(mods.resolve("create-old.jar"), "META-INF/mods.toml");
        Files.write(mods.resolve("broken.jar"), new byte[10]);
        Files.createDirectories(mods.resolve("folder.jar"));
        List<WebMods.Found> found = List.of(new WebMods.Found(mods.resolve("create.jar"), mods("create", "6.0")));
        List<WebMods.Jar> jars = WebMods.withLibraries(WebMods.topLevel(found, mods), mods);
        List<String> names = jars.stream().map(WebMods.Jar::file).toList();
        h.assertTrue(names.equals(List.of("create.jar", "kotlin-lib.jar")) && jars.get(1).mods().isEmpty() && jars.get(1).size() > 0,
                "a library (no mods.toml) is listed with no mods; a mod jar Forge passed over, a broken jar and a folder stay out for the panel to read: " + names);

        MemoryBackend db = new MemoryBackend();
        Storage alpha = Storage.startWith(server, db, "alpha");
        alpha.drain();
        AtomicLong now = new AtomicLong(1_700_000_000_000L);
        try {
            Storage.useForTests(alpha);
            WebAgent.useForTests(true, null, null);
            WebActions.useForTests(KEY, null, null);
            db.saveWebMods(new StorageBackend.WebMods("hub", 1L, PTERO.toLowerCase(java.util.Locale.ROOT), "x"));
            db.saveWebMods(new StorageBackend.WebMods("beta", 1L, "", "y"));
            WebMods.useForTests(() -> found, mods, PTERO, now::get);
            db.setFailing(true);
            WebMods.onServerStarted(server);
            alpha.drain();
            h.assertTrue(!WebMods.written(), "the database away at start: not written");
            int tries = db.webModsWrites;
            WebMods.tick();
            alpha.drain();
            h.assertTrue(!WebMods.written() && db.webModsWrites == tries, "not tried again before 30 seconds");
            db.setFailing(false);
            now.addAndGet(WebMods.RETRY_MS);
            WebMods.tick();
            alpha.drain();
            List<String> servers = db.loadWebMods().stream().map(StorageBackend.WebMods::server).sorted().toList();
            h.assertTrue(WebMods.written() && servers.equals(List.of("alpha", "beta")),
                    "tried again after 30 seconds and written; the row of the server's old name on the same Pterodactyl server is gone, another server's kept: " + servers);
            int before = db.webModsWrites;
            now.addAndGet(WebMods.RETRY_MS * 3);
            WebMods.tick();
            alpha.drain();
            h.assertTrue(db.webModsWrites == before && WebMods.written(), "nothing more to write once written");

            WebMods.onServerStopping();
            WebAgent.useForTests(false, null, null);
            WebMods.onServerStarted(server);
            alpha.drain();
            int off = db.webModsWrites;
            WebAgent.useForTests(true, null, null);
            WebMods.tick();
            alpha.drain();
            h.assertTrue(db.webModsWrites == off && !WebMods.written(), "the panel turned on here: not at once");
            now.addAndGet(WebMods.RETRY_MS);
            WebMods.tick();
            alpha.drain();
            h.assertTrue(db.webModsWrites == off + 1 && WebMods.written(), "but within 30 seconds, with no restart");
        } finally {
            db.setFailing(false);
            WebMods.useReal();
            WebActions.useReal();
            WebAgent.useReal();
            Storage.useForTests(null);
            alpha.close();
        }
        h.succeed();
    }

    @GameTest(template = EMPTY)
    public void the_countdown_shows_its_titles_at_60_30_and_5_to_1_then_ends(GameTestHelper h) {
        MinecraftServer server = h.getLevel().getServer();
        AtomicLong t = new AtomicLong(System.currentTimeMillis());
        List<WebMaintenance.Shown> shown = new ArrayList<>();
        WebActions.useForTests(KEY, t::get, null);
        WebAgent.useForTests(true, null, null);
        WebMaintenance.useForTests(t::get, (s, x) -> shown.add(x), (s, x) -> { });
        try {
            long start = t.get();
            WebActions.Answer a = WebActions.handle(server, action("OWNER", "mw0-" + marker(), start, "maintenance_warning"));
            h.assertTrue(a != null && a.ok() && a.data() != null && a.data().getAsJsonObject().get("endsAt").getAsLong() == start + 60_000L,
                    "started; the answer says when it ends: " + a);
            h.assertTrue(shown.size() == 1 && shown.get(0).seconds() == 60, "the first title at once: " + shown);
            WebMaintenance.Shown first = shown.get(0);
            h.assertTrue(first.title().equals("Server going down") && first.subtitle().equals("Maintenance in 60 s: please leave now") && first.chat().contains("60 s"),
                    "as D1063 words it: " + first);
            JsonObject snap = WebSnapshot.build(server, Storage.currentServerId(), List.of(), t.get());
            h.assertTrue(snap.has("maintenanceUntil") && snap.get("maintenanceUntil").getAsLong() == start + 60_000L, "the snapshot carries it while it runs");
            for (int i = 0; i < 125; i++) { // 62.5 s in half seconds
                t.addAndGet(500);
                WebMaintenance.tick(server);
            }
            List<Integer> secs = shown.stream().map(WebMaintenance.Shown::seconds).toList();
            h.assertTrue(secs.equals(List.of(60, 30, 5, 4, 3, 2, 1)), "each mark once, in order (D1048): " + secs);
            h.assertTrue(WebMaintenance.endsAt() == 0, "over at 0");
            snap = WebSnapshot.build(server, Storage.currentServerId(), List.of(), t.get());
            h.assertTrue(!snap.has("maintenanceUntil"), "and the snapshot no longer carries it");
            List<LogEntry> log = ActionLog.recent(server, 200, false, List.of(LogEntry.MODS)).stream().filter(e -> e.actor().startsWith(BY)).toList();
            h.assertTrue(log.stream().anyMatch(e -> e.text().startsWith("maintenance countdown started")) && log.stream().anyMatch(e -> e.text().startsWith("maintenance countdown ended")),
                    "the start and the end in the Action Log as Mods (D1055): " + log);
            h.assertTrue(LogEntry.KINDS.contains(LogEntry.MODS) && !LogEntry.PUBLIC_KINDS.contains(LogEntry.MODS), "a staff-only kind the log knows");
        } finally {
            WebMaintenance.useReal();
            WebActions.useReal();
            WebAgent.useReal();
        }
        h.succeed();
    }

    @GameTest(template = EMPTY)
    public void owners_only_one_at_a_time_and_cancel_tells_the_players(GameTestHelper h) {
        MinecraftServer server = h.getLevel().getServer();
        AtomicLong t = new AtomicLong(System.currentTimeMillis());
        List<WebMaintenance.Shown> shown = new ArrayList<>();
        List<String> said = new ArrayList<>();
        WebActions.useForTests(KEY, t::get, null);
        WebAgent.useForTests(true, null, null);
        WebMaintenance.useForTests(t::get, (s, x) -> shown.add(x), (s, x) -> said.add(x));
        try {
            for (String rank : List.of("MODERATOR", "ADMIN")) {
                WebActions.Answer no = WebActions.handle(server, action(rank, "mw1-" + rank + marker(), t.get(), "maintenance_warning"));
                h.assertTrue(no != null && !no.ok() && no.message().equals(WebMaintenance.OWNERS_ONLY), rank + ": refused: " + no);
            }
            h.assertTrue(WebMaintenance.endsAt() == 0 && shown.isEmpty(), "nothing started, nobody told");
            WebActions.Answer cancelNone = WebActions.handle(server, action("OWNER", "mw2-" + marker(), t.get(), "maintenance_cancel"));
            h.assertTrue(cancelNone != null && !cancelNone.ok() && cancelNone.message().startsWith("No maintenance countdown"), "nothing to cancel: said: " + cancelNone);

            h.assertTrue(WebActions.handle(server, action("OWNER", "mw3-" + marker(), t.get(), "maintenance_warning")).ok(), "an Owner starts it");
            t.addAndGet(10_000);
            WebMaintenance.tick(server);
            WebActions.Answer again = WebActions.handle(server, action("OWNER", "mw4-" + marker(), t.get(), "maintenance_warning"));
            h.assertTrue(again != null && !again.ok() && again.message().contains("already running") && again.message().contains("50 s left"), "one at a time: " + again);

            WebActions.Answer adminCancel = WebActions.handle(server, action("ADMIN", "mw5-" + marker(), t.get(), "maintenance_cancel"));
            h.assertTrue(adminCancel != null && !adminCancel.ok() && adminCancel.message().equals(WebMaintenance.OWNERS_ONLY) && WebMaintenance.endsAt() > 0,
                    "an Admin cannot cancel it either: " + adminCancel);
            WebActions.Answer cancel = WebActions.handle(server, action("OWNER", "mw6-" + marker(), t.get(), "maintenance_cancel"));
            h.assertTrue(cancel != null && cancel.ok() && WebMaintenance.endsAt() == 0, "an Owner cancels it: " + cancel);
            h.assertTrue(said.size() == 1 && said.get(0).contains("Cancelled") && said.get(0).contains("staying up"), "players are told they can stay: " + said);
            int before = shown.size();
            for (int i = 0; i < 120; i++) {
                t.addAndGet(500);
                WebMaintenance.tick(server);
            }
            h.assertTrue(shown.size() == before, "no title after a cancel: " + shown);
            boolean logged = ActionLog.recent(server, 200, false, List.of(LogEntry.MODS)).stream()
                    .anyMatch(e -> e.actor().startsWith(BY) && e.text().equals("maintenance countdown cancelled"));
            h.assertTrue(logged, "the cancel in the Action Log");
            h.assertTrue(WebActions.handle(server, action("OWNER", "mw7-" + marker(), t.get(), "maintenance_warning")).ok(), "and a new countdown may start after a cancel");
        } finally {
            WebMaintenance.useReal();
            WebActions.useReal();
            WebAgent.useReal();
        }
        h.succeed();
    }

    @GameTest(template = EMPTY)
    public void a_lag_spike_past_two_marks_shows_only_the_newer(GameTestHelper h) {
        h.assertTrue(WebMaintenance.dueMark(0, 60_000) == 0, "60 s left at the start: the 60 s mark");
        h.assertTrue(WebMaintenance.dueMark(1, 45_000) == -1 && WebMaintenance.dueMark(1, 30_001) == -1, "nothing between 60 and 30");
        h.assertTrue(WebMaintenance.dueMark(1, 30_000) == 1, "30 s");
        h.assertTrue(WebMaintenance.dueMark(2, 3_500) == 3, "from 30 s straight to 3.5 s left: only the 4 s mark, not 5 and 4");
        h.assertTrue(WebMaintenance.dueMark(5, -200) == 6, "past the end with 1 still owed: 1 is shown");
        h.assertTrue(WebMaintenance.dueMark(7, 0) == -1, "every mark shown: none");
        h.succeed();
    }
}
