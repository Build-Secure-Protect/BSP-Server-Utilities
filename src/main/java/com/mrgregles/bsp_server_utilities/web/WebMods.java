package com.mrgregles.bsp_server_utilities.web;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import com.mrgregles.bsp_server_utilities.BSPServerUtilities;
import com.mrgregles.bsp_server_utilities.storage.Storage;
import com.mrgregles.bsp_server_utilities.storage.StorageBackend;
import net.minecraft.server.MinecraftServer;
import org.jetbrains.annotations.Nullable;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.function.LongSupplier;
import java.util.function.Supplier;
import java.util.regex.Pattern;

/**
 * This server's mod list for the staff panel's MODS tab (SU-246; D1043, D1044): each jar directly in the {@code mods}
 * folder (never one inside another jar, never a library from elsewhere) with its file name, size, time and the mods it
 * holds (id and version, as Forge loaded them). Written once each time the server starts, as this server's row in
 * {@code <prefix>web_mods}, signed like the snapshots so the panel can trust it, with Pterodactyl's id for this server
 * ({@code P_SERVER_UUID}) so the panel finds it there by itself. The list can only change across a restart: Forge
 * loads mods at start-up. The snapshot says {@code modList} once this start's row is written.
 */
public final class WebMods {
    public static final int VERSION = 1;
    private static final Gson GSON = new GsonBuilder().disableHtmlEscaping().create();
    private static final Pattern UUID_TEXT = Pattern.compile("[0-9a-fA-F]{8}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{12}");

    /** One mod in a jar: its id and version as Forge read them. */
    public record Mod(String id, String version) {
    }

    /** One file Forge loaded mods from: where it is, and the mods in it. */
    public record Found(Path path, List<Mod> mods) {
    }

    /** One jar of the list: its name in {@code mods}, its size in bytes, when it was last changed, and its mods. */
    public record Jar(String file, long size, long modifiedMs, List<Mod> mods) {
    }

    private static Supplier<List<Found>> source = WebMods::fromForge;
    private static Supplier<Path> modsDir = () -> net.minecraftforge.fml.loading.FMLPaths.MODSDIR.get();
    private static Supplier<String> ptero = () -> System.getenv("P_SERVER_UUID");
    private static LongSupplier clock = System::currentTimeMillis;
    private static volatile boolean written;
    /** This start's row while it waits for the table (a failed write is tried again), and when next. */
    private static volatile StorageBackend.WebMods waiting;
    private static volatile long retryAt;
    /** Between this server's start and its stop; and when the list is next made if the panel was off or keyless at start. */
    private static volatile boolean started;
    private static volatile long nextCheck;
    public static final long RETRY_MS = 30_000L;

    private WebMods() {
    }

    /** Whether this start's list is in the shared table (the snapshot's {@code modList}). */
    public static boolean written() {
        return written;
    }

    /** Every mod file Forge loaded, with its mods. */
    private static List<Found> fromForge() {
        List<Found> out = new ArrayList<>();
        for (net.minecraftforge.forgespi.language.IModFileInfo f : net.minecraftforge.fml.ModList.get().getModFiles()) {
            try {
                List<Mod> mods = new ArrayList<>();
                for (net.minecraftforge.forgespi.language.IModInfo m : f.getMods()) {
                    mods.add(new Mod(m.getModId(), String.valueOf(m.getVersion())));
                }
                out.add(new Found(f.getFile().getFilePath(), mods));
            } catch (RuntimeException odd) {
                // a file Forge describes oddly: left out of the list, never the whole list lost
            }
        }
        return out;
    }

    /**
     * The jars directly in {@code dir}: a path whose folder is {@code dir} itself and whose name ends in {@code .jar}
     * (any case). A jar inside another jar lives in that jar's own file system, so it never matches; nor does anything in
     * a folder below {@code mods}. Sorted by file name; a file that cannot be read for its size or time is kept with 0.
     */
    public static List<Jar> topLevel(List<Found> found, Path dir) {
        Path mods;
        try {
            mods = dir.toAbsolutePath().normalize();
        } catch (RuntimeException e) {
            return List.of();
        }
        List<Jar> out = new ArrayList<>();
        for (Found f : found) {
            Path p;
            try {
                if (f.path() == null || f.path().getFileSystem() != mods.getFileSystem()) {
                    continue; // inside another jar (jar-in-jar), or nowhere on disk
                }
                p = f.path().toAbsolutePath().normalize();
            } catch (RuntimeException e) {
                continue;
            }
            Path name = p.getFileName();
            if (name == null || !mods.equals(p.getParent()) || !name.toString().toLowerCase(Locale.ROOT).endsWith(".jar")) {
                continue;
            }
            long size = 0, modified = 0;
            try {
                size = Files.size(p);
                modified = Files.getLastModifiedTime(p).toMillis();
            } catch (Exception unreadable) {
                // kept: the panel checks the file against its own listing anyway
            }
            out.add(new Jar(name.toString(), size, modified, List.copyOf(f.mods())));
        }
        out.sort(Comparator.comparing(Jar::file));
        return out;
    }

    /**
     * The jars directly in {@code dir} that {@code listed} leaves out and that hold no {@code META-INF/mods.toml}:
     * libraries Forge loaded no mod from, kept in the list with no mods so the panel knows them without reading them
     * (D1044, SU-252). A jar left out that has a {@code mods.toml} (one Forge passed over, such as an older copy of a mod
     * also in the folder) or that cannot be opened stays out of the list: the panel reads it itself (D1045).
     */
    public static List<Jar> withLibraries(List<Jar> listed, Path dir) {
        java.util.Set<String> known = new java.util.HashSet<>();
        listed.forEach(j -> known.add(j.file()));
        List<Jar> out = new ArrayList<>(listed);
        try (java.util.stream.Stream<Path> files = Files.list(dir)) {
            for (Path p : (Iterable<Path>) files::iterator) {
                String name = p.getFileName().toString();
                if (known.contains(name) || !name.toLowerCase(Locale.ROOT).endsWith(".jar") || !Files.isRegularFile(p, java.nio.file.LinkOption.NOFOLLOW_LINKS)) {
                    continue;
                }
                try (java.util.zip.ZipFile z = new java.util.zip.ZipFile(p.toFile())) {
                    if (z.getEntry("META-INF/mods.toml") != null) {
                        continue;
                    }
                } catch (Exception unreadable) {
                    continue;
                }
                try {
                    out.add(new Jar(name, Files.size(p), Files.getLastModifiedTime(p).toMillis(), List.of()));
                } catch (Exception unreadable) {
                    // left out: the panel reads it
                }
            }
        } catch (Exception e) {
            return listed;
        }
        out.sort(Comparator.comparing(Jar::file));
        return out;
    }

    /** Pterodactyl's id for this server when {@code P_SERVER_UUID} holds one, else "". */
    public static String pteroId(@Nullable String env) {
        String t = env == null ? "" : env.trim();
        return UUID_TEXT.matcher(t).matches() ? t.toLowerCase(Locale.ROOT) : "";
    }

    /** The row's JSON (the contract in docs/API.md, "The mod list"). */
    public static JsonObject json(String serverId, long atMs, String pteroId, List<Jar> jars) {
        JsonObject o = new JsonObject();
        o.addProperty("v", VERSION);
        o.addProperty("server", serverId);
        o.addProperty("at", atMs);
        o.addProperty("ptero", pteroId);
        JsonArray list = new JsonArray();
        for (Jar j : jars) {
            JsonObject jo = new JsonObject();
            jo.addProperty("file", j.file());
            jo.addProperty("size", j.size());
            jo.addProperty("modified", j.modifiedMs());
            JsonArray ids = new JsonArray();
            for (Mod m : j.mods()) {
                JsonObject mo = new JsonObject();
                mo.addProperty("id", m.id());
                mo.addProperty("version", m.version());
                ids.add(mo);
            }
            jo.add("mods", ids);
            list.add(jo);
        }
        o.add("jars", list);
        return o;
    }

    /**
     * At server start: the list written to the shared table, signed with the action key, when the panel is on here and
     * storage is shared. Nothing without a key (the panel would drop an unsigned row) or while the panel is off.
     */
    public static void onServerStarted(MinecraftServer server) {
        written = false;
        waiting = null;
        started = true;
        make();
    }

    /** The list made and written, when the panel is on here with a key and shared storage. */
    private static void make() {
        nextCheck = clock.getAsLong() + RETRY_MS;
        Storage s = Storage.active();
        byte[] key = WebActions.currentKey();
        if (!WebAgent.enabled() || s == null || key == null) {
            return;
        }
        List<Jar> jars;
        try {
            Path dir = modsDir.get();
            jars = withLibraries(topLevel(source.get(), dir), dir);
        } catch (RuntimeException e) {
            BSPServerUtilities.LOGGER.warn("BSP-Server Utilities: the mod list for the staff panel could not be read ({})", e.toString());
            return;
        }
        long now = clock.getAsLong();
        String signed = WebActions.signText(key, GSON.toJson(json(s.serverId(), now, pteroId(ptero.get()), jars)));
        StorageBackend.WebMods row = new StorageBackend.WebMods(s.serverId(), now, pteroId(ptero.get()), signed);
        waiting = row;
        write(s, row);
    }

    private static void write(Storage s, StorageBackend.WebMods row) {
        retryAt = Long.MAX_VALUE; // none while this write is queued
        s.submit(() -> {
            s.backend().saveWebMods(row);
            if (waiting == row) {
                waiting = null;
                written = true;
            }
        }, failed -> retryAt = clock.getAsLong() + RETRY_MS);
    }

    /** Every server tick: a list whose write failed (the database away at start) is tried again every 30 seconds. */
    public static void tick() {
        StorageBackend.WebMods row = waiting;
        if (row == null) {
            if (started && !written && clock.getAsLong() >= nextCheck) {
                make(); // the panel turned on, or its key set, while the server runs (SU-252): no restart needed
            }
            return;
        }
        if (clock.getAsLong() < retryAt) {
            return;
        }
        Storage s = Storage.active();
        if (s == null) {
            return;
        }
        write(s, row);
    }

    /** The server stopping: nothing more to write for this start. */
    public static void onServerStopping() {
        waiting = null;
        started = false;
    }

    // ------------------------------------------------------------------ tests

    /** Tests: the files Forge "loaded", the mods folder, Pterodactyl's id and the clock (null leaves that one as it is). */
    public static void useForTests(@Nullable Supplier<List<Found>> files, @Nullable Path dir, @Nullable String pteroEnv, @Nullable LongSupplier time) {
        if (files != null) {
            source = files;
        }
        if (dir != null) {
            modsDir = () -> dir;
        }
        if (pteroEnv != null) {
            ptero = () -> pteroEnv;
        }
        if (time != null) {
            clock = time;
        }
    }

    public static void useReal() {
        source = WebMods::fromForge;
        modsDir = () -> net.minecraftforge.fml.loading.FMLPaths.MODSDIR.get();
        ptero = () -> System.getenv("P_SERVER_UUID");
        clock = System::currentTimeMillis;
        written = false;
        waiting = null;
        started = false;
        nextCheck = 0;
    }
}
