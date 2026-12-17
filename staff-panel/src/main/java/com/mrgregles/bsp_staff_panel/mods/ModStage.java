package com.mrgregles.bsp_staff_panel.mods;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.DirectoryStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.security.SecureRandom;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.locks.ReentrantLock;
import java.util.function.LongSupplier;
import java.util.regex.Pattern;

/**
 * The MODS tab's batch of jars waiting to be applied (SU-247): one batch for the whole network, kept in a folder beside
 * the panel's jar ({@code mods-staging/}). Each jar comes in one upload, streamed to disk and counted as it is read, cut
 * off past {@link #MAX_JAR} (Cloudflare refuses a request over 100 MB, so a bigger jar goes by SFTP). It is read with
 * {@link JarReader} before it joins the batch, and refused there with a plain reason.
 *
 * <p>Refused as well: a second upload while one is in progress, the same jar twice, two jars of one name, and two jars
 * sharing a mod id (the batch would leave both on a server). A jar leaves the batch when the Owner removes it, when the
 * batch is applied ({@link #clear}), or 24 hours after it was uploaded. Only files this class names
 * ({@code <12 hex>.jar}, {@code .json}, {@code .part}) are ever touched in the folder.
 */
public final class ModStage {
    /** The biggest jar taken: under Cloudflare's 100 MB per request, with room to spare. */
    public static final long MAX_JAR = 95_000_000L;
    /** The most jars in one batch, and their most bytes together, so a mistake cannot fill the panel's disk. */
    public static final int MAX_JARS = 40;
    public static final long MAX_TOTAL = 1_500_000_000L;
    /** How long a jar waits in the batch. */
    public static final long KEEP_MS = 24 * 60 * 60 * 1000L;
    public static final String TOO_BIG = " is over 95 MB, Cloudflare's limit for one upload. Put it on the servers by SFTP instead.";
    private static final Pattern ID = Pattern.compile("[0-9a-f]{12}"),
            NAME = Pattern.compile("[A-Za-z0-9][A-Za-z0-9._+()\\[\\] -]{0,126}\\.[jJ][aA][rR]");
    private static final SecureRandom RANDOM = new SecureRandom();

    /** One jar in the batch. */
    public record Staged(String id, String file, long size, String sha1, List<JarReader.Mod> mods, String by, long at) {
        public JsonObject json(long keepMs) {
            JsonObject o = new JsonObject();
            o.addProperty("id", id);
            o.addProperty("file", file);
            o.addProperty("size", size);
            o.addProperty("sha1", sha1);
            JsonArray ms = new JsonArray();
            for (JarReader.Mod m : mods) {
                JsonObject x = new JsonObject();
                x.addProperty("id", m.id());
                x.addProperty("version", m.version());
                ms.add(x);
            }
            o.add("mods", ms);
            o.addProperty("by", by);
            o.addProperty("at", at);
            o.addProperty("until", at + keepMs);
            return o;
        }
    }

    private final Path dir;
    private final LongSupplier clock;
    private final Map<String, Staged> staged = new LinkedHashMap<>();
    private final ReentrantLock uploading = new ReentrantLock();
    private final long maxJar;

    /** The batch kept in {@code dir} (made if missing); what an earlier run left there is read again, a broken jar dropped. */
    public ModStage(Path dir, LongSupplier clock) throws IOException {
        this(dir, clock, MAX_JAR);
    }

    /** As above with a smaller cap, for tests that should not write 95 MB. */
    ModStage(Path dir, LongSupplier clock, long maxJar) throws IOException {
        this.dir = dir.toAbsolutePath().normalize();
        this.clock = clock;
        this.maxJar = maxJar;
        Files.createDirectories(this.dir);
        load();
    }

    public Path dir() {
        return dir;
    }

    private synchronized void load() throws IOException {
        List<Path> files = new ArrayList<>();
        try (DirectoryStream<Path> d = Files.newDirectoryStream(dir)) {
            d.forEach(files::add);
        }
        for (Path p : files) {
            String n = p.getFileName().toString();
            String id = n.contains(".") ? n.substring(0, n.indexOf('.')) : n;
            if (!ID.matcher(id).matches()) {
                continue; // not ours: never touched
            }
            if (n.equals(id + ".part")) {
                Files.deleteIfExists(p); // an upload the panel's stop cut short
            } else if (n.equals(id + ".json")) {
                try {
                    JsonObject o = JsonParser.parseString(Files.readString(p, StandardCharsets.UTF_8)).getAsJsonObject();
                    Path jar = dir.resolve(id + ".jar");
                    String file = o.get("file").getAsString();
                    JarReader.Read r = JarReader.read(jar, file);
                    staged.put(id, new Staged(id, file, r.size(), r.sha1(), r.mods(), o.get("by").getAsString(), o.get("at").getAsLong()));
                } catch (Exception broken) {
                    System.out.println("[panel] MODS: dropped staged jar " + id + ": " + broken.getMessage());
                    drop(id);
                }
            }
        }
        for (Path p : files) { // a jar left without its record
            String n = p.getFileName().toString();
            if (n.endsWith(".jar") && ID.matcher(n.substring(0, n.length() - 4)).matches() && !staged.containsKey(n.substring(0, n.length() - 4))) {
                Files.deleteIfExists(p);
            }
        }
        sweep();
    }

    /** The batch, oldest upload first, after dropping jars past their 24 hours. */
    public synchronized List<Staged> list() {
        sweep();
        return staged.values().stream().sorted(Comparator.comparingLong(Staged::at).thenComparing(Staged::file)).toList();
    }

    /** Drops jars uploaded {@link #KEEP_MS} ago or more; how many went. */
    private volatile java.util.function.BooleanSupplier pinned = () -> false;

    /** While {@code p} holds, {@link #sweep()} takes nothing (a batch running with these jars). */
    public void pinWhile(java.util.function.BooleanSupplier p) {
        this.pinned = p;
    }

    /** Whether a jar is uploading right now. */
    public boolean uploadingNow() {
        return uploading.isLocked();
    }

    public synchronized int sweep() {
        if (pinned.getAsBoolean()) {
            return 0;
        }
        long now = clock.getAsLong();
        List<String> old = staged.values().stream().filter(s -> now - s.at() >= KEEP_MS).map(Staged::id).toList();
        old.forEach(this::drop);
        return old.size();
    }

    /** Takes one jar out of the batch; false if it was not there. */
    public synchronized boolean remove(String id) {
        if (id == null || !staged.containsKey(id)) {
            return false;
        }
        drop(id);
        return true;
    }

    /** Empties the batch (once applied). */
    public synchronized void clear() {
        new ArrayList<>(staged.keySet()).forEach(this::drop);
    }

    /** The staged file of a jar, to upload to the servers. */
    public synchronized Path file(String id) {
        return staged.containsKey(id) ? dir.resolve(id + ".jar") : null;
    }

    private void drop(String id) {
        staged.remove(id);
        for (String ext : new String[]{".jar", ".json", ".part"}) {
            try {
                Files.deleteIfExists(dir.resolve(id + ext));
            } catch (IOException e) {
                System.out.println("[panel] MODS: could not delete " + id + ext + ": " + e.getMessage());
            }
        }
    }

    /** Whether {@code name} may be a staged jar's name: a plain file name ending in .jar, no folders. */
    public static boolean goodName(String name) {
        return name != null && NAME.matcher(name).matches() && !name.contains("..");
    }

    /**
     * Streams one jar from {@code in} into the batch. {@code length} is the request's stated size, or -1; the bytes are
     * counted either way and the upload is cut off past {@link #MAX_JAR}.
     */
    public Staged upload(String by, String name, long length, InputStream in) throws JarReader.Refused, IOException {
        if (!goodName(name)) {
            throw new JarReader.Refused("Refused: \"" + (name == null ? "" : name.length() > 60 ? name.substring(0, 60) + "…" : name)
                    + "\" is not a jar's file name (letters, digits and . _ - + ( ) [ ] and spaces, ending in .jar).");
        }
        if (length > maxJar) {
            throw new JarReader.Refused(name + TOO_BIG);
        }
        if (!uploading.tryLock()) {
            throw new JarReader.Refused("Another jar is uploading: wait for it to finish, then send " + name + " again.");
        }
        try {
            synchronized (this) {
                sweep();
                if (staged.size() >= MAX_JARS) {
                    throw new JarReader.Refused("The batch already has " + MAX_JARS + " jars, the most it takes: apply it or remove some first.");
                }
                long total = staged.values().stream().mapToLong(Staged::size).sum();
                if (total + Math.max(0, length) > MAX_TOTAL) {
                    throw new JarReader.Refused("The batch would pass " + MAX_TOTAL / 1_000_000_000.0 + " GB: apply it or remove some jars first.");
                }
                for (Staged s : staged.values()) {
                    if (s.file().equalsIgnoreCase(name)) {
                        throw new JarReader.Refused("A jar named " + name + " is already in the batch: remove it first to send it again.");
                    }
                }
            }
            String id = newId();
            Path part = dir.resolve(id + ".part");
            long got = 0;
            try {
                try (OutputStream out = Files.newOutputStream(part)) {
                    byte[] buf = new byte[64 * 1024];
                    int n;
                    while ((n = in.read(buf)) > 0) {
                        got += n;
                        if (got > maxJar) {
                            throw new JarReader.Refused(name + TOO_BIG);
                        }
                        out.write(buf, 0, n);
                    }
                }
                if (length >= 0 && got != length) {
                    throw new JarReader.Refused(name + " stopped part way (" + got + " of " + length + " bytes came): send it again.");
                }
                if (got == 0) {
                    throw new JarReader.Refused(name + " is empty.");
                }
                JarReader.Read r = JarReader.read(part, name);
                synchronized (this) {
                    for (Staged s : staged.values()) {
                        if (s.sha1().equals(r.sha1())) {
                            throw new JarReader.Refused(name + " is the same jar as " + s.file() + ", already in the batch.");
                        }
                        for (JarReader.Mod m : r.mods()) {
                            if (s.mods().stream().anyMatch(x -> x.id().equals(m.id()))) {
                                throw new JarReader.Refused(name + " has the mod id " + m.id() + ", which " + s.file()
                                        + " in this batch has too: a server would end up with both. Remove one first.");
                            }
                        }
                    }
                    long at = clock.getAsLong();
                    JsonObject rec = new JsonObject();
                    rec.addProperty("file", name);
                    rec.addProperty("by", by);
                    rec.addProperty("at", at);
                    Files.move(part, dir.resolve(id + ".jar"), StandardCopyOption.ATOMIC_MOVE);
                    Files.writeString(dir.resolve(id + ".json"), rec.toString(), StandardCharsets.UTF_8);
                    Staged s = new Staged(id, name, r.size(), r.sha1(), r.mods(), by, at);
                    staged.put(id, s);
                    return s;
                }
            } catch (JarReader.Refused | IOException | RuntimeException e) {
                synchronized (this) {
                    drop(id);
                }
                throw e;
            }
        } finally {
            uploading.unlock();
        }
    }

    private String newId() {
        while (true) {
            byte[] b = new byte[6];
            RANDOM.nextBytes(b);
            String id = HexFormat.of().formatHex(b).toLowerCase(Locale.ROOT);
            synchronized (this) {
                if (!staged.containsKey(id) && !Files.exists(dir.resolve(id + ".part"))) {
                    return id;
                }
            }
        }
    }
}
