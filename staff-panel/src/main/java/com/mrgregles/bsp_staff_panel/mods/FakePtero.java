package com.mrgregles.bsp_staff_panel.mods;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.function.LongSupplier;

/**
 * An in-memory Pterodactyl for JUnit and {@code --demo} (SU-248): servers with files, states and the key's permissions,
 * acting as Wings does where it matters (a move onto an existing file is refused, a move or an upload makes the folder it
 * needs, a stop takes a moment) and with the same {@link Ptero.Paths} refusals as {@link PteroClient}. Every call is
 * recorded ({@link #calls}); a call can be made to fail ({@link #failNext}), a node to be unreachable, a server's stop to
 * hang ({@link #stuck}).
 */
public final class FakePtero implements Ptero {
    /** Everything bsp-deployer is given (D1047). */
    public static final List<String> DEPLOYER = List.of("control.console", "control.start", "control.stop", "control.restart", "file.read", "file.read-content",
            "file.create", "file.update", "websocket.connect");

    /** One server's files: a path to its bytes; folders as their own set. */
    public static final class FakeServer {
        public final Server server;
        public final Map<String, byte[]> files = new TreeMap<>();
        public final Map<String, Long> modified = new TreeMap<>();
        public final Set<String> dirs = new HashSet<>(Set.of("/", "/mods"));
        public State state = State.RUNNING;
        public boolean stuck;

        FakeServer(Server server) {
            this.server = server;
        }
    }

    private final Map<String, FakeServer> servers = new LinkedHashMap<>();
    private final Set<String> unreachable = new HashSet<>();
    private final Map<String, Failed> failNext = new LinkedHashMap<>();
    private final List<String> calls = new ArrayList<>();
    private final LongSupplier clock;
    private Failed down;
    private final Map<String, int[]> failAfter = new LinkedHashMap<>();
    private final Map<String, Failed> failAfterWith = new LinkedHashMap<>();
    /** Uploads arrive one byte short (an upload cut off on the way). */
    public boolean shortUploads;

    public FakePtero(LongSupplier clock) {
        this.clock = clock;
    }

    /** Adds a server the key sees, with bsp-deployer's permissions; its short id is the first 8 of its UUID. */
    public synchronized FakeServer add(String uuid, String name, String node) {
        return add(uuid, name, node, false, DEPLOYER);
    }

    public synchronized FakeServer add(String uuid, String name, String node, boolean owner, List<String> permissions) {
        FakeServer s = new FakeServer(new Server(uuid.substring(0, 8), uuid, name, node, owner, List.copyOf(permissions)));
        servers.put(s.server.identifier(), s);
        return s;
    }

    public synchronized FakeServer server(String id) {
        return servers.get(id);
    }

    /** Puts a file (folders made), as if it had been there. */
    public synchronized void put(String id, String path, byte[] bytes) {
        FakeServer s = servers.get(id);
        s.files.put(path, bytes);
        s.modified.put(path, clock.getAsLong());
        mkdirs(s, path.substring(0, path.lastIndexOf('/')));
    }

    /** Makes the next call named {@code op} (e.g. {@code rename}) on {@code id} (or any server, with null) fail. */
    public synchronized void failNext(String op, String id, int status, String message) {
        failNext.put(op + " " + (id == null ? "*" : id), new Failed(status, message));
    }

    /** Lets {@code ok} calls named {@code op} on {@code id} through, then fails the next one. */
    public synchronized void failAfter(String op, String id, int ok, int status, String message) {
        failAfter.put(op + " " + id, new int[]{ok});
        failAfterWith.put(op + " " + id, new Failed(status, message));
    }

    private final Set<String> lostAnswers = new HashSet<>();
    private final Map<String, int[]> failFrom = new HashMap<>();

    /** Lets {@code ok} calls named {@code op} on {@code id} through, then fails every later one (until cleared with -1). */
    public synchronized void failFrom(String op, String id, int ok) {
        if (ok < 0) {
            failFrom.remove(op + " " + id);
        } else {
            failFrom.put(op + " " + id, new int[]{ok});
        }
    }

    /** The next {@code rename} on {@code id} is made, then its answer is lost (a timeout, a proxy's 502). */
    public synchronized void loseAnswer(String op, String id) {
        lostAnswers.add(op + " " + id);
    }

    /** Pterodactyl itself down: every call fails until set back to null. */
    public synchronized void down(Failed f) {
        this.down = f;
    }

    public synchronized void unreachable(String node, boolean u) {
        if (u) {
            unreachable.add(node);
        } else {
            unreachable.remove(node);
        }
    }

    /** Every call so far, as {@code "op server args"}. */
    public synchronized List<String> calls() {
        return List.copyOf(calls);
    }

    private FakeServer call(String op, String id, String args) throws Failed {
        calls.add(op + " " + id + (args.isEmpty() ? "" : " " + args));
        if (down != null) {
            throw down;
        }
        Failed f = failNext.remove(op + " " + id);
        if (f == null) {
            f = failNext.remove(op + " *");
        }
        int[] left = failAfter.get(op + " " + id);
        if (f == null && left != null && left[0]-- <= 0) {
            failAfter.remove(op + " " + id);
            f = failAfterWith.remove(op + " " + id);
        }
        int[] from = failFrom.get(op + " " + id);
        if (f == null && from != null && from[0]-- <= 0) {
            f = new Failed(500, "Pterodactyl answered 500: Wings is restarting.");
        }
        if (f != null) {
            throw f;
        }
        FakeServer s = servers.get(id);
        if (s == null) {
            throw new Failed(404, "Pterodactyl answered 404: the requested resource does not exist on this server.");
        }
        return s;
    }

    private void need(FakeServer s, String permission) throws Failed {
        if (!s.server.permissions().contains(permission) && !s.server.permissions().contains("*")) {
            throw new Failed(403, "Pterodactyl answered 403: This action is unauthorized.");
        }
    }

    private void mkdirs(FakeServer s, String dir) {
        for (String d = dir; d.length() > 1; d = d.substring(0, Math.max(1, d.lastIndexOf('/')))) {
            s.dirs.add(d);
        }
    }

    @Override
    public synchronized List<Server> servers() throws Failed {
        calls.add("servers");
        if (down != null) {
            throw down;
        }
        Failed f = failNext.remove("servers *");
        if (f != null) {
            throw f;
        }
        return servers.values().stream().map(s -> s.server).toList();
    }

    @Override
    public synchronized List<Entry> list(String id, String dir) throws Failed {
        Paths.need(Paths.listable(dir), "the folder", dir);
        FakeServer s = call("list", id, dir);
        need(s, "file.read");
        if (!s.dirs.contains(dir)) { // as the network's Wings answers a missing folder (SU-257): not 404
            throw new Failed(500, "Pterodactyl answered 500 to GET files/list: There was an error while communicating with the machine running this server.");
        }
        List<Entry> out = new ArrayList<>();
        String prefix = dir.equals("/") ? "/" : dir + "/";
        for (String d : s.dirs) {
            if (d.startsWith(prefix) && d.length() > prefix.length() && d.indexOf('/', prefix.length()) < 0) {
                out.add(new Entry(d.substring(prefix.length()), false, 0, 0));
            }
        }
        for (Map.Entry<String, byte[]> e : s.files.entrySet()) {
            String p = e.getKey();
            if (p.startsWith(prefix) && p.indexOf('/', prefix.length()) < 0) {
                out.add(new Entry(p.substring(prefix.length()), true, e.getValue().length, s.modified.getOrDefault(p, 0L)));
            }
        }
        return out;
    }

    @Override
    public synchronized State state(String id) throws Failed {
        return call("state", id, "").state;
    }

    @Override
    public synchronized long download(String id, String file, Path to, long max) throws Failed {
        Paths.need(Paths.jar(file), "the jar", file);
        FakeServer s = call("download", id, file);
        need(s, "file.read-content");
        if (unreachable.contains(s.server.node())) {
            throw new Failed(0, "Wings could not be reached at " + s.server.node() + ".");
        }
        byte[] b = s.files.get(file);
        if (b == null) {
            throw new Failed(404, "Wings answered 404 to the download of " + file + ": The requested resource was not found on this server.");
        }
        if (b.length > max) {
            throw new Failed(0, file + " is over " + max / 1_000_000 + " MB: the MODS tab does not read it.");
        }
        try {
            Files.write(to, b);
        } catch (IOException e) {
            throw new Failed(0, "The download of " + file + " broke off: " + e.getMessage());
        }
        return b.length;
    }

    @Override
    public synchronized void upload(String id, String dir, String name, Path from) throws Failed {
        Paths.need(dir != null && dir.startsWith("/mods-new/") && Paths.folder(dir) && Paths.jarName(name), "the upload", dir + "/" + name);
        FakeServer s = call("upload", id, dir + "/" + name);
        need(s, "file.create");
        if (unreachable.contains(s.server.node())) {
            throw new Failed(0, "Wings could not be reached at " + s.server.node() + ".");
        }
        try {
            byte[] b = Files.readAllBytes(from);
            put(id, dir + "/" + name, shortUploads ? java.util.Arrays.copyOf(b, Math.max(0, b.length - 1)) : b);
        } catch (IOException e) {
            throw new Failed(0, "The staged jar " + name + " is gone from the panel's disk.");
        }
    }

    @Override
    public synchronized void rename(String id, String from, String to) throws Failed {
        Paths.need(Paths.jar(from), "the move from", from);
        Paths.need(Paths.jar(to), "the move to", to);
        FakeServer s = call("rename", id, from + " -> " + to);
        need(s, "file.update");
        if (!s.files.containsKey(from)) {
            return; // as Wings: a move whose source is missing answers 204 and does nothing (audit); the panel checks what is where
        }
        if (s.files.containsKey(to)) {
            throw new Failed(400, "Pterodactyl answered 400 to PUT files/rename: Cannot move or rename file, destination already exists.");
        }
        s.files.put(to, s.files.remove(from));
        s.modified.put(to, s.modified.remove(from));
        mkdirs(s, to.substring(0, to.lastIndexOf('/')));
        if (lostAnswers.remove("rename " + id)) {
            throw new Failed(502, "Pterodactyl answered 502: Bad Gateway.");
        }
    }

    @Override
    public synchronized void createFolder(String id, String dir) throws Failed {
        Paths.need(Paths.folder(dir), "the folder", dir);
        FakeServer s = call("createFolder", id, dir);
        need(s, "file.create");
        String parent = dir.lastIndexOf('/') <= 0 ? "/" : dir.substring(0, dir.lastIndexOf('/'));
        if (!parent.equals("/") && !s.dirs.contains(parent)) { // stricter than Wings (which makes parents): the panel never relies on that
            throw new Failed(500, "Pterodactyl answered 500 to POST files/create-folder: There was an error while communicating with the machine running this server.");
        }
        s.dirs.add(dir);
    }

    @Override
    public synchronized void power(String id, String signal) throws Failed {
        if (!Paths.SIGNALS.contains(signal)) {
            throw new Failed(0, "Refused before sending: the power signal \"" + Paths.shown(signal) + "\" (only start, stop and kill).");
        }
        FakeServer s = call("power", id, signal);
        need(s, "control." + (signal.equals("kill") ? "stop" : signal));
        switch (signal) {
            case "start" -> s.state = s.state == State.OFFLINE ? State.STARTING : s.state;
            case "stop" -> s.state = s.state == State.OFFLINE ? State.OFFLINE : s.stuck ? State.STOPPING : State.OFFLINE;
            default -> {
                s.state = State.OFFLINE;
                s.stuck = false;
            }
        }
    }

    @Override
    public synchronized void command(String id, String command) throws Failed {
        if (command == null || command.isBlank() || command.length() > 256 || command.chars().anyMatch(c -> c < 0x20)) {
            throw new Failed(0, "Refused before sending: a console command must be one line of at most 256 characters.");
        }
        FakeServer s = call("command", id, command);
        need(s, "control.console");
        if (s.state != State.RUNNING && s.state != State.STARTING) {
            throw new Failed(502, "Pterodactyl answered 502: Server must be online in order to send commands.");
        }
    }

    @Override
    public synchronized Reach wings(String id) {
        try {
            FakeServer s = call("wings", id, "");
            return unreachable.contains(s.server.node()) ? new Reach(false, 5000, "Wings could not be reached at " + s.server.node() + ".")
                    : new Reach(true, 12, s.server.node());
        } catch (Failed f) {
            return new Reach(false, 0, f.getMessage());
        }
    }

    /** A server that has finished starting (the fake's STARTING stays until told). */
    public synchronized void started(String id) {
        servers.get(id).state = State.RUNNING;
    }
}
