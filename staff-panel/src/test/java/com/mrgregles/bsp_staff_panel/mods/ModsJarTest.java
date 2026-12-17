package com.mrgregles.bsp_staff_panel.mods;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.util.HexFormat;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.atomic.AtomicReference;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * The MODS tab's jar reader and batch (SU-247): mod ids from {@code [[mods]]} only, {@code ${file.jarVersion}} from the
 * manifest, the SHA-1, the refusals with their reasons; the batch streamed to disk with the 95 MB cut, one upload at a
 * time, no two jars sharing a mod id, name or content, kept 24 hours and read again after a restart, and only its own
 * files ever touched.
 */
class ModsJarTest {
    @TempDir
    Path tmp;

    /** A real mod's kind of mods.toml: comments, dependencies, a long description holding text that looks like a header. */
    static final String CREATE_TOML = """
            # This is an example mods.toml file.
            modLoader="javafml" #mandatory
            loaderVersion="[47,)"
            license='MIT'
            issueTrackerURL="https://example.invalid/issues"

            [[mods]] # the mod
            modId="create"
            version="${file.jarVersion}"
            displayName="Create"
            logoFile="logo.png"
            authors="someone, \\"quoted\\" someone"
            description='''
            Not a header: [[mods]]
            modId="fake_one"
            '''

            [[dependencies.create]]
                modId="forge"
                mandatory=true
                versionRange="[47,)"
                ordering="NONE"
                side="BOTH"
            [[dependencies.create]]
                modId="flywheel"
                mandatory=true
                versionRange="[0.6.11,0.6.12)"
            [modproperties.create]
                catalogueItemIcon = { item = "create:cogwheel", tags = ["a", "]"] }
            """;

    static byte[] jar(String toml, String implementationVersion) throws IOException {
        return jar(toml, implementationVersion, "");
    }

    /** A jar with {@code toml} as its mods.toml (none if null), the manifest's version (none if null) and some filler. */
    static byte[] jar(String toml, String implementationVersion, String filler) throws IOException {
        ByteArrayOutputStream b = new ByteArrayOutputStream();
        try (ZipOutputStream z = new ZipOutputStream(b)) {
            z.putNextEntry(new ZipEntry("META-INF/MANIFEST.MF"));
            z.write(("Manifest-Version: 1.0\r\n" + (implementationVersion == null ? "" : "Implementation-Version: " + implementationVersion + "\r\n") + "\r\n")
                    .getBytes(StandardCharsets.UTF_8));
            if (toml != null) {
                z.putNextEntry(new ZipEntry("META-INF/mods.toml"));
                z.write(toml.getBytes(StandardCharsets.UTF_8));
            }
            z.putNextEntry(new ZipEntry("com/example/Filler.class"));
            z.write(("filler" + filler).getBytes(StandardCharsets.UTF_8));
        }
        return b.toByteArray();
    }

    static String toml(String... ids) {
        StringBuilder s = new StringBuilder("modLoader=\"javafml\"\nloaderVersion=\"[47,)\"\nlicense=\"MIT\"\n");
        for (String id : ids) {
            s.append("[[mods]]\nmodId=\"").append(id).append("\"\nversion=\"1.0.").append(id.length()).append("\"\n");
        }
        return s.toString();
    }

    private Path file(String name, byte[] b) throws IOException {
        Path p = tmp.resolve(name);
        Files.write(p, b);
        return p;
    }

    private static String sha1(byte[] b) throws Exception {
        return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-1").digest(b));
    }

    // ------------------------------------------------------------------ the reader

    @Test
    void a_real_mods_toml_gives_its_mod_with_the_manifest_s_version_and_nothing_from_other_tables() throws Exception {
        byte[] b = jar(CREATE_TOML, "0.5.1.j");
        JarReader.Read r = JarReader.read(file("create-1.20.1-0.5.1.j.jar", b), "create-1.20.1-0.5.1.j.jar");
        assertEquals(List.of(new JarReader.Mod("create", "0.5.1.j")), r.mods(), "forge and flywheel are dependencies, fake_one is in a description");
        assertEquals(sha1(b), r.sha1());
        assertEquals(b.length, r.size());
    }

    @Test
    void several_mods_in_one_jar_are_all_kept_in_order_and_missing_versions_are_forge_s() throws Exception {
        String t = """
                [[ mods ]]
                "modId" = 'alpha_lib'
                version = "${file.jarVersion}-forge" # a suffix kept
                [[mods]]
                modId = "beta\\u005fmod"
                displayName = \"\"\"
                Beta
                [[mods]]
                modId="not_this"\"\"\"
                """;
        assertEquals(List.of(new JarReader.Mod("alpha_lib", "0.0NONE-forge"), new JarReader.Mod("beta_mod", "1")),
                JarReader.read(file("two.jar", jar(t, null)), "two.jar").mods(), "no Implementation-Version: Forge's 0.0NONE; no version: Forge's 1");
    }

    @Test
    void a_jar_that_is_no_forge_mod_is_refused_with_a_reason() throws Exception {
        String noToml = assertThrows(JarReader.Refused.class, () -> JarReader.read(file("lib.jar", jar(null, "1")), "lib.jar")).getMessage();
        assertTrue(noToml.contains("lib.jar has no META-INF/mods.toml") && noToml.contains("SFTP"), noToml);
        String noMods = assertThrows(JarReader.Refused.class,
                () -> JarReader.read(file("deps.jar", jar("modLoader=\"javafml\"\n[[dependencies.x]]\nmodId=\"forge\"\n", "1")), "deps.jar")).getMessage();
        assertTrue(noMods.contains("no [[mods]]") && noMods.contains("SFTP"), noMods);
        String notZip = assertThrows(JarReader.Refused.class, () -> JarReader.read(file("text.jar", "just text".getBytes()), "text.jar")).getMessage();
        assertTrue(notZip.contains("is not a jar"), notZip);
    }

    @Test
    void bad_mod_ids_and_broken_toml_are_refused() throws Exception {
        for (String[] c : new String[][]{
                {"[[mods]]\nmodId=\"Create\"\n", "Forge does not accept"},
                {"[[mods]]\nmodId=\"x\"\n", "Forge does not accept"},
                {"[[mods]]\nversion=\"1\"\n", "without a modId"},
                {"[[mods]]\nmodId=\"same\"\n[[mods]]\nmodId=\"same\"\n", "twice"},
                {"[[mods]]\nmodId=\"open\n", "cannot be read"},
                {"[[mods]]\nmodId=\"a_b\" junk\n", "cannot be read"},
                {"[[mods]\nmodId=\"a_b\"\n", "cannot be read"},
                {"[[mods]]\ndescription='''never closed\n", "cannot be read"}}) {
            String m = assertThrows(JarReader.Refused.class, () -> JarReader.mods(c[0], "1", "m.jar"), c[0]).getMessage();
            assertTrue(m.contains(c[1]), c[0] + " -> " + m);
        }
        String big = "# " + "x".repeat(JarReader.MAX_TEXT) + "\n" + toml("huge");
        String m = assertThrows(JarReader.Refused.class, () -> JarReader.read(file("big.jar", jar(big, "1")), "big.jar")).getMessage();
        assertTrue(m.contains("over 256 KB"), m);
    }

    // ------------------------------------------------------------------ the batch

    private static InputStream in(byte[] b) {
        return new ByteArrayInputStream(b);
    }

    @Test
    void a_jar_joins_the_batch_on_disk_and_is_there_again_after_a_restart() throws Exception {
        AtomicLong clock = new AtomicLong(1_000_000);
        Path dir = tmp.resolve("mods-staging");
        Files.createDirectories(dir);
        Files.writeString(dir.resolve("notes.txt"), "the Owner's own file");
        Files.writeString(dir.resolve("abcdefabcdef.part"), "an upload cut short by a stop");
        ModStage st = new ModStage(dir, clock::get);
        assertFalse(Files.exists(dir.resolve("abcdefabcdef.part")), "a cut-short upload is cleared at the start");
        byte[] b = jar(CREATE_TOML, "0.5.1.j");
        ModStage.Staged s = st.upload("Mrgregles", "create-1.20.1-0.5.1.j.jar", b.length, in(b));
        assertEquals(List.of("create"), s.mods().stream().map(JarReader.Mod::id).toList());
        assertEquals(sha1(b), s.sha1());
        assertTrue(Files.exists(dir.resolve(s.id() + ".jar")) && Files.exists(dir.resolve(s.id() + ".json")));
        assertEquals(dir.resolve(s.id() + ".jar"), st.file(s.id()));
        assertEquals("0.5.1.j", s.json(ModStage.KEEP_MS).getAsJsonArray("mods").get(0).getAsJsonObject().get("version").getAsString());
        assertEquals(1_000_000 + ModStage.KEEP_MS, s.json(ModStage.KEEP_MS).get("until").getAsLong());

        ModStage again = new ModStage(dir, clock::get);
        assertEquals(List.of(s), again.list(), "the batch is read again after a restart");
        assertTrue(Files.exists(dir.resolve("notes.txt")), "a file the batch did not make is never touched");
    }

    @Test
    void the_95_mb_cut_refuses_a_stated_size_unread_and_cuts_a_stream_that_runs_over() throws Exception {
        assertEquals(95_000_000L, ModStage.MAX_JAR);
        Path dir = tmp.resolve("s");
        ModStage st = new ModStage(dir, () -> 1L, 5_000);
        InputStream never = new InputStream() {
            @Override
            public int read() {
                throw new AssertionError("a jar stated as too big is refused before its body is read");
            }
        };
        String m = assertThrows(JarReader.Refused.class, () -> st.upload("Mrgregles", "huge.jar", 5_001, never)).getMessage();
        assertEquals("huge.jar is over 95 MB, Cloudflare's limit for one upload. Put it on the servers by SFTP instead.", m);
        byte[] padded = new byte[6_000]; // no stated size: counted as it comes, cut past the cap
        String cut = assertThrows(JarReader.Refused.class, () -> st.upload("Mrgregles", "huge.jar", -1, in(padded))).getMessage();
        assertTrue(cut.endsWith(ModStage.TOO_BIG), cut);
        try (var files = Files.list(dir)) {
            assertEquals(0, files.count(), "nothing is left on disk");
        }
        byte[] b = jar(toml("short_one"), "1");
        String part = assertThrows(JarReader.Refused.class, () -> st.upload("Mrgregles", "short.jar", b.length + 10, in(b))).getMessage();
        assertTrue(part.contains("stopped part way"), part);
        assertTrue(st.list().isEmpty());
    }

    @Test
    void the_batch_refuses_bad_names_a_jar_twice_and_two_jars_with_one_mod_id() throws Exception {
        ModStage st = new ModStage(tmp.resolve("s"), () -> 1L);
        byte[] a = jar(toml("alpha_mod", "shared_mod"), "1");
        for (String bad : new String[]{"../alpha.jar", "a/b.jar", "alpha.zip", ".jar", "", "alpha..jar", "C:\\alpha.jar"}) {
            assertThrows(JarReader.Refused.class, () -> st.upload("Mrgregles", bad, a.length, in(a)), bad);
        }
        st.upload("Mrgregles", "alpha-1.0.jar", a.length, in(a));
        assertTrue(assertThrows(JarReader.Refused.class, () -> st.upload("Mrgregles", "ALPHA-1.0.JAR", a.length, in(a))).getMessage().contains("already in the batch"));
        assertTrue(assertThrows(JarReader.Refused.class, () -> st.upload("Mrgregles", "alpha-copy.jar", a.length, in(a))).getMessage().contains("the same jar as alpha-1.0.jar"));
        byte[] b = jar(toml("shared_mod"), "2");
        String twice = assertThrows(JarReader.Refused.class, () -> st.upload("Mrgregles", "shared-2.0.jar", b.length, in(b))).getMessage();
        assertTrue(twice.contains("has the mod id shared_mod, which alpha-1.0.jar in this batch has too"), twice);
        byte[] lib = jar(null, "1");
        assertTrue(assertThrows(JarReader.Refused.class, () -> st.upload("Mrgregles", "lib.jar", lib.length, in(lib))).getMessage().contains("SFTP"));
        assertEquals(1, st.list().size());
        try (var files = Files.list(st.dir())) {
            assertEquals(2, files.count(), "only the one staged jar and its record are on disk");
        }
    }

    @Test
    void one_upload_at_a_time() throws Exception {
        ModStage st = new ModStage(tmp.resolve("s"), () -> 1L);
        byte[] a = jar(toml("slow_mod"), "1");
        CountDownLatch reading = new CountDownLatch(1), go = new CountDownLatch(1);
        InputStream slow = new InputStream() {
            int i;

            @Override
            public int read() throws IOException {
                if (i == 0) {
                    reading.countDown();
                    try {
                        go.await(5, TimeUnit.SECONDS);
                    } catch (InterruptedException e) {
                        throw new IOException(e);
                    }
                }
                return i < a.length ? a[i++] & 0xff : -1;
            }
        };
        AtomicReference<Object> first = new AtomicReference<>();
        Thread t = new Thread(() -> {
            try {
                first.set(st.upload("Mrgregles", "slow.jar", a.length, slow));
            } catch (Exception e) {
                first.set(e);
            }
        });
        t.start();
        assertTrue(reading.await(5, TimeUnit.SECONDS));
        byte[] b = jar(toml("other_mod"), "1");
        String m = assertThrows(JarReader.Refused.class, () -> st.upload("Mrgregles", "other.jar", b.length, in(b))).getMessage();
        assertTrue(m.contains("Another jar is uploading"), m);
        go.countDown();
        t.join(5_000);
        assertTrue(first.get() instanceof ModStage.Staged, String.valueOf(first.get()));
        assertNotNull(st.upload("Mrgregles", "other.jar", b.length, in(b)), "taken once the first is done");
    }

    @Test
    void jars_leave_after_24_hours_when_removed_or_when_the_batch_is_cleared() throws Exception {
        AtomicLong clock = new AtomicLong(0);
        ModStage st = new ModStage(tmp.resolve("s"), clock::get);
        byte[] a = jar(toml("first_mod"), "1"), b = jar(toml("second_mod"), "1"), c = jar(toml("third_mod"), "1");
        ModStage.Staged first = st.upload("Mrgregles", "first.jar", a.length, in(a));
        clock.set(60_000);
        ModStage.Staged second = st.upload("Mrgregles", "second.jar", b.length, in(b));
        clock.set(ModStage.KEEP_MS - 1);
        assertEquals(2, st.list().size());
        clock.set(ModStage.KEEP_MS);
        assertEquals(List.of(second), st.list(), "the first went after 24 hours");
        assertFalse(Files.exists(st.dir().resolve(first.id() + ".jar")));
        assertTrue(st.remove(second.id()));
        assertFalse(st.remove(second.id()));
        assertFalse(st.remove("../../etc"));
        st.upload("Mrgregles", "third.jar", c.length, in(c));
        st.clear();
        assertTrue(st.list().isEmpty());
        try (var files = Files.list(st.dir())) {
            assertEquals(0, files.count());
        }
    }

    @Test
    void the_batch_has_a_most_jars() throws Exception {
        ModStage st = new ModStage(tmp.resolve("s"), () -> 1L);
        for (int i = 0; i < ModStage.MAX_JARS; i++) {
            byte[] b = jar(toml("mod_" + i), "1");
            st.upload("Mrgregles", "mod-" + i + ".jar", b.length, in(b));
        }
        byte[] b = jar(toml("one_more"), "1");
        assertTrue(assertThrows(JarReader.Refused.class, () -> st.upload("Mrgregles", "one-more.jar", b.length, in(b))).getMessage().contains("40 jars"));
    }
}
