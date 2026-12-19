package com.mrgregles.bsp_staff_panel.mods;

import java.nio.file.Path;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.regex.Pattern;

/**
 * Pterodactyl's Client API as the MODS tab uses it (SU-248; D1043, D1046, D1047), with bsp-deployer's key: the servers
 * the key sees, a folder's listing, a server's state, a jar downloaded or uploaded through Wings' signed addresses, a
 * file renamed or a folder made, a power signal and a console command. {@link PteroClient} talks to the real panel;
 * {@link FakePtero} stands in for JUnit and {@code --demo}.
 *
 * <p>Both refuse, before anything is sent, every path outside the MODS tab's three places ({@link Paths}): the jars
 * directly in {@code /mods}, and the folders {@code /mods-old/...} and {@code /mods-new/...}. Uploads go only into
 * {@code /mods-new/...}. Nothing here can delete a file: the API's delete is never called.
 */
public interface Ptero {
    /** A server the key sees: its short id (for every call), its UUID ({@code P_SERVER_UUID}), its name and node, and what the key may do there. */
    record Server(String identifier, String uuid, String name, String node, boolean owner, List<String> permissions) {
    }

    /** One entry of a folder's listing. */
    record Entry(String name, boolean file, long size, long modifiedMs) {
    }

    /** A server's power state, as Pterodactyl names it. */
    enum State {
        RUNNING, STARTING, STOPPING, OFFLINE, UNKNOWN;

        public static State of(String s) {
            try {
                return valueOf(s.trim().toUpperCase(Locale.ROOT));
            } catch (RuntimeException e) {
                return UNKNOWN;
            }
        }
    }

    /** Whether a node's Wings answered, how fast, and what was wrong if not. */
    record Reach(boolean reached, long ms, String message) {
    }

    /** A call Pterodactyl or Wings refused or that could not be made; the message never holds the key. */
    final class Failed extends Exception {
        private final int status;

        public Failed(int status, String message) {
            super(message);
            this.status = status;
        }

        /** The HTTP status, or 0 when no answer came (refused locally, no connection, a timeout). */
        public int status() {
            return status;
        }
    }

    /** The servers the key sees, with its permissions on each. */
    List<Server> servers() throws Failed;

    /** A folder's entries ({@link Paths#listable}). */
    List<Entry> list(String server, String dir) throws Failed;

    State state(String server) throws Failed;

    /** Downloads a jar ({@link Paths#jar}) to {@code to}, refusing more than {@code max} bytes; its size. */
    long download(String server, String file, Path to, long max) throws Failed;

    /** Uploads {@code from} as {@code dir/name}; {@code dir} is under {@code /mods-new/}. */
    void upload(String server, String dir, String name, Path from) throws Failed;

    /** Moves one jar ({@link Paths#jar} both); Wings refuses when {@code to} exists and makes {@code to}'s folder. */
    void rename(String server, String from, String to) throws Failed;

    /** Makes one folder ({@link Paths#folder}) whose parent exists. Use {@link #ensureFolder} to make it and its parents. */
    void createFolder(String server, String dir) throws Failed;

    /**
     * A folder's entries, or none when it does not exist. Its parent is listed first, from {@code /} down: every Wings
     * since 1.11 answers a missing folder with 500 ("openat2 mods-old: file does not exist"), which looks like any other
     * failure (SU-257), so a missing folder is never asked for. Matched by name, whatever its kind: Wings lists a link
     * to a folder as a file, and a real file of that name makes the listing fail loudly rather than look empty.
     */
    default List<Entry> listIfThere(String server, String dir) throws Failed {
        Paths.need(Paths.listable(dir), "the folder", dir);
        if (!"/".equals(dir)) {
            int slash = dir.lastIndexOf('/');
            String parent = slash <= 0 ? "/" : dir.substring(0, slash), name = dir.substring(slash + 1);
            if (listIfThere(server, parent).stream().noneMatch(e -> e.name().equals(name))) {
                return List.of();
            }
        }
        return list(server, dir);
    }

    /** {@link #listIfThere} with the server's main folder already listed (a plan lists it once per server). */
    default List<Entry> listIfThere(String server, String dir, List<Entry> root) throws Failed {
        Paths.need(Paths.listable(dir), "the folder", dir);
        int slash = dir.lastIndexOf('/');
        if (slash != 0 || dir.length() < 2) {
            return listIfThere(server, dir);
        }
        String name = dir.substring(1);
        return root.stream().anyMatch(e -> e.name().equals(name)) ? list(server, dir) : List.of();
    }

    /** Makes {@code dir} ({@link Paths#folder}) and any parent missing, one level at a time; nothing when it exists. */
    default void ensureFolder(String server, String dir) throws Failed {
        Paths.need(Paths.folder(dir), "the folder", dir);
        int slash = dir.lastIndexOf('/');
        String parent = slash <= 0 ? "/" : dir.substring(0, slash), name = dir.substring(slash + 1);
        if (!"/".equals(parent)) {
            ensureFolder(server, parent);
        }
        if (list(server, parent).stream().noneMatch(e -> e.name().equals(name))) {
            try {
                createFolder(server, dir);
            } catch (Failed f) { // an answer lost after the folder was made (a 502 through Cloudflare): made is made (audit)
                if (list(server, parent).stream().noneMatch(e -> e.name().equals(name))) {
                    throw f;
                }
            }
        }
    }

    /** {@code start}, {@code stop} or {@code kill}; never {@code restart} (D1049: stop, files, then start). */
    void power(String server, String signal) throws Failed;

    /** A console command (the warning's fallback, D1047). */
    void command(String server, String command) throws Failed;

    /** Whether the node of {@code server} answers at the address Pterodactyl signs uploads for. */
    Reach wings(String server);

    /** The MODS tab's places, checked before every call (D1050: never anything in {@code /mods} but the jars named). */
    final class Paths {
        private static final Pattern FOLDER = Pattern.compile("[A-Za-z0-9._-]{1,64}");
        public static final Set<String> SIGNALS = Set.of("start", "stop", "kill");

        private Paths() {
        }

        /** {@code /}, {@code /mods}, or a folder in {@code /mods-old} or {@code /mods-new} (or those two themselves). */
        public static boolean listable(String dir) {
            return "/".equals(dir) || "/mods".equals(dir) || folder(dir);
        }

        /** {@code /mods-old} or {@code /mods-new}, or folders below them, plain names only. */
        public static boolean folder(String dir) {
            if (dir == null) {
                return false;
            }
            for (String top : new String[]{"/mods-old", "/mods-new"}) {
                if (dir.equals(top)) {
                    return true;
                }
                if (dir.startsWith(top + "/")) {
                    String[] parts = dir.substring(top.length() + 1).split("/", -1);
                    if (parts.length > 4) {
                        return false;
                    }
                    for (String p : parts) {
                        if (!FOLDER.matcher(p).matches() || p.equals(".") || p.equals("..")) {
                            return false;
                        }
                    }
                    return true;
                }
            }
            return false;
        }

        /** A jar directly in {@code /mods}, or in a folder of {@link #folder}. */
        public static boolean jar(String path) {
            if (path == null) {
                return false;
            }
            int slash = path.lastIndexOf('/');
            if (slash < 0) {
                return false;
            }
            String dir = path.substring(0, slash), name = path.substring(slash + 1);
            return ("/mods".equals(dir) || folder(dir)) && jarName(name);
        }

        /** A server's short id or UUID, as {@link #servers} gives them, or the newer {@code serv_…} id Pterodactyl can be set to give (audit). */
        public static boolean server(String id) {
            return id != null && (id.matches("[0-9a-f]{8}") || id.matches("[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}")
                    || id.matches("serv_[A-Za-z2-7]{4,64}"));
        }

        /** A plain file name ending in .jar: no slashes, quotes or control characters, not hidden. */
        public static boolean jarName(String name) {
            if (name == null || name.length() < 5 || name.length() > 200 || name.startsWith(".") || name.contains("..")) {
                return false;
            }
            for (int i = 0; i < name.length(); i++) {
                char c = name.charAt(i);
                if (c == '/' || c == '\\' || c == '"' || c < 0x20 || c == 0x7f) {
                    return false;
                }
            }
            return name.toLowerCase(Locale.ROOT).endsWith(".jar");
        }

        /** Throws unless {@code ok}; the message names the path, the reason being always the same rule. */
        static void need(boolean ok, String what, String path) throws Failed {
            if (!ok) {
                throw new Failed(0, "Refused before sending: " + what + " " + shown(path) + " is outside the MODS tab's places (jars in /mods, folders in /mods-old and /mods-new).");
            }
        }

        static String shown(String s) {
            if (s == null) {
                return "(none)";
            }
            String t = s.replaceAll("\\p{Cntrl}", "?");
            return t.length() > 120 ? t.substring(0, 120) + "…" : t;
        }
    }
}
