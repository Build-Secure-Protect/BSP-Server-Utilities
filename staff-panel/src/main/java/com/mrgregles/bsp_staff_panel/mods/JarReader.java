package com.mrgregles.bsp_staff_panel.mods;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.jar.Manifest;
import java.util.regex.Pattern;
import java.util.zip.ZipEntry;
import java.util.zip.ZipException;
import java.util.zip.ZipFile;

/**
 * What a jar uploaded to the MODS tab holds (SU-247; D1053): the mod ids and versions in the {@code [[mods]]} tables of
 * its {@code META-INF/mods.toml}, and its SHA-1. A jar with no {@code [[mods]]} is refused: libraries and other files go
 * by SFTP.
 *
 * <p>The TOML is read by a small reader of the parts {@code mods.toml} uses (tables, arrays of tables, plain keys, the four
 * kinds of string, comments), not by a library: only {@code modId} and {@code version} of each {@code [[mods]]} table are
 * kept, and anything else (a {@code [[dependencies.x]]} table, a long description) is stepped over, never mistaken for a
 * mod. {@code ${file.jarVersion}} becomes the manifest's {@code Implementation-Version}, as Forge does, or Forge's own
 * {@code 0.0NONE} without one.
 */
public final class JarReader {
    /** Forge's rule for a mod id. */
    public static final Pattern MOD_ID = Pattern.compile("[a-z][a-z0-9_]{1,63}");
    /** The most of {@code mods.toml} or the manifest read: a bigger one is refused rather than unpacked. */
    public static final int MAX_TEXT = 256 * 1024;
    /** Forge's version when {@code ${file.jarVersion}} has no {@code Implementation-Version} to stand for. */
    public static final String NO_JAR_VERSION = "0.0NONE";
    public static final String SFTP = "Use SFTP for libraries and other files.";

    private JarReader() {
    }

    /** One mod in the jar. */
    public record Mod(String id, String version) {
    }

    /** What the jar holds: its mods in the order {@code mods.toml} lists them, and its SHA-1 (lower-case hex). */
    public record Read(List<Mod> mods, String sha1, long size) {
        public List<String> ids() {
            return mods.stream().map(Mod::id).toList();
        }
    }

    /** A jar the MODS tab will not take, with the reason to show. */
    public static final class Refused extends Exception {
        private final boolean notAMod;

        public Refused(String message) {
            this(message, false);
        }

        Refused(String message, boolean notAMod) {
            super(message);
            this.notAMod = notAMod;
        }

        /** True when the jar opened fine but adds no mod (no {@code mods.toml}, or no {@code [[mods]]}): a library, not a broken jar. */
        public boolean notAMod() {
            return notAMod;
        }
    }

    /** Reads {@code jar}; {@code name} is the file name shown in a refusal. */
    public static Read read(Path jar, String name) throws Refused, IOException {
        String toml, manifest;
        try (ZipFile z = new ZipFile(jar.toFile(), StandardCharsets.UTF_8)) {
            toml = text(z, "META-INF/mods.toml", name);
            manifest = text(z, "META-INF/MANIFEST.MF", name);
        } catch (ZipException notZip) {
            throw new Refused(name + " is not a jar (it does not open as a zip file).");
        }
        if (toml == null) {
            throw new Refused(name + " has no META-INF/mods.toml, so it is not a Forge mod. " + SFTP, true);
        }
        String jarVersion = NO_JAR_VERSION;
        if (manifest != null) {
            String v = new Manifest(new java.io.ByteArrayInputStream(manifest.getBytes(StandardCharsets.UTF_8))).getMainAttributes().getValue("Implementation-Version");
            if (v != null && !v.isBlank()) {
                jarVersion = v.trim();
            }
        }
        List<Mod> mods = mods(toml, jarVersion, name);
        return new Read(mods, sha1(jar), Files.size(jar));
    }

    /** The mods in a {@code mods.toml}'s text, {@code ${file.jarVersion}} standing for {@code jarVersion}. */
    public static List<Mod> mods(String toml, String jarVersion, String name) throws Refused {
        List<Map<String, String>> tables;
        try {
            tables = new Toml(toml).modsTables();
        } catch (IllegalArgumentException bad) {
            throw new Refused(name + ": its META-INF/mods.toml cannot be read (" + bad.getMessage() + ").");
        }
        if (tables.isEmpty()) {
            throw new Refused(name + " has no [[mods]] in its META-INF/mods.toml, so it adds no mod. " + SFTP, true);
        }
        List<Mod> out = new ArrayList<>();
        for (Map<String, String> t : tables) {
            String id = t.get("modId");
            if (id == null || id.isEmpty()) {
                throw new Refused(name + " has a [[mods]] without a modId.");
            }
            if (!MOD_ID.matcher(id).matches()) {
                throw new Refused(name + " has the mod id \"" + shown(id) + "\", which Forge does not accept (a-z, 0-9 and _, 2 to 64 long, starting with a letter).");
            }
            if (out.stream().anyMatch(m -> m.id().equals(id))) {
                throw new Refused(name + " lists the mod id " + id + " twice.");
            }
            String v = t.getOrDefault("version", "1").replace("${file.jarVersion}", jarVersion);
            out.add(new Mod(id, v));
        }
        return List.copyOf(out);
    }

    private static String shown(String s) {
        return s.length() > 40 ? s.substring(0, 40) + "…" : s;
    }

    private static String text(ZipFile z, String entry, String name) throws IOException, Refused {
        ZipEntry e = z.getEntry(entry);
        if (e == null || e.isDirectory()) {
            return null;
        }
        try (InputStream in = z.getInputStream(e)) {
            byte[] b = in.readNBytes(MAX_TEXT + 1); // the entry's stated size is not trusted
            if (b.length > MAX_TEXT) {
                throw new Refused(name + ": its " + entry + " is over " + MAX_TEXT / 1024 + " KB, which no real mod needs.");
            }
            return new String(b, StandardCharsets.UTF_8);
        } catch (ZipException bad) {
            throw new Refused(name + ": its " + entry + " is damaged (" + bad.getMessage() + ").");
        }
    }

    /** A file's SHA-1, lower-case hex. */
    public static String sha1(Path file) throws IOException {
        MessageDigest d = sha1();
        try (InputStream in = Files.newInputStream(file)) {
            byte[] buf = new byte[64 * 1024];
            int n;
            while ((n = in.read(buf)) > 0) {
                d.update(buf, 0, n);
            }
        }
        return HexFormat.of().formatHex(d.digest());
    }

    static MessageDigest sha1() {
        try {
            return MessageDigest.getInstance("SHA-1");
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }

    /**
     * The TOML that {@code mods.toml} needs: each line is a {@code [table]}, a {@code [[array.of.tables]]}, a
     * {@code key = value} or a comment. Only plain values of {@code [[mods]]} tables are kept; arrays and inline tables are
     * stepped over, strings of every kind (multi-line ones too) are read so that nothing inside one is taken for a header.
     */
    static final class Toml {
        private final String s;
        private int i;

        Toml(String s) {
            this.s = s.startsWith("﻿") ? s.substring(1) : s;
        }

        List<Map<String, String>> modsTables() {
            List<Map<String, String>> out = new ArrayList<>();
            Map<String, String> current = null;
            while (true) {
                skipBlankAndComments();
                if (i >= s.length()) {
                    return out;
                }
                char c = s.charAt(i);
                if (c == '[') {
                    boolean array = i + 1 < s.length() && s.charAt(i + 1) == '[';
                    i += array ? 2 : 1;
                    String header = key();
                    spaces();
                    expect(']');
                    if (array) {
                        expect(']');
                    }
                    endOfLine();
                    current = array && header.equals("mods") ? new LinkedHashMap<>() : null;
                    if (current != null) {
                        out.add(current);
                    }
                } else {
                    String k = key();
                    spaces();
                    expect('=');
                    spaces();
                    String v = value();
                    endOfLine();
                    if (current != null && v != null && !current.containsKey(k)) {
                        current.put(k, v);
                    }
                }
            }
        }

        private void skipBlankAndComments() {
            while (i < s.length()) {
                char c = s.charAt(i);
                if (c == ' ' || c == '\t' || c == '\r' || c == '\n') {
                    i++;
                } else if (c == '#') {
                    while (i < s.length() && s.charAt(i) != '\n') {
                        i++;
                    }
                } else {
                    return;
                }
            }
        }

        private void spaces() {
            while (i < s.length() && (s.charAt(i) == ' ' || s.charAt(i) == '\t')) {
                i++;
            }
        }

        private void expect(char c) {
            if (i >= s.length() || s.charAt(i) != c) {
                throw bad("expected " + c);
            }
            i++;
        }

        private void endOfLine() {
            spaces();
            if (i < s.length() && s.charAt(i) == '#') {
                while (i < s.length() && s.charAt(i) != '\n') {
                    i++;
                }
            }
            if (i < s.length() && s.charAt(i) == '\r') {
                i++;
            }
            if (i < s.length() && s.charAt(i) != '\n') {
                throw bad("unexpected text after a value");
            }
        }

        /** A key, dotted or not, bare or quoted; its parts joined by dots. */
        private String key() {
            StringBuilder k = new StringBuilder();
            while (true) {
                spaces();
                if (i >= s.length()) {
                    throw bad("a key ends the file");
                }
                char c = s.charAt(i);
                if (c == '"') {
                    i++;
                    k.append(basic());
                } else if (c == '\'') {
                    i++;
                    k.append(literal());
                } else {
                    int from = i;
                    while (i < s.length() && (Character.isLetterOrDigit(s.charAt(i)) || s.charAt(i) == '_' || s.charAt(i) == '-')) {
                        i++;
                    }
                    if (i == from) {
                        throw bad("expected a key");
                    }
                    k.append(s, from, i);
                }
                spaces();
                if (i < s.length() && s.charAt(i) == '.') {
                    i++;
                    k.append('.');
                } else {
                    return k.toString();
                }
            }
        }

        /** A value: a string's text, a bare value's text, or null for an array or inline table (stepped over). */
        private String value() {
            if (i >= s.length()) {
                throw bad("a value ends the file");
            }
            char c = s.charAt(i);
            if (s.startsWith("\"\"\"", i)) {
                i += 3;
                return multiBasic();
            }
            if (s.startsWith("'''", i)) {
                i += 3;
                return multiLiteral();
            }
            if (c == '"') {
                i++;
                return basic();
            }
            if (c == '\'') {
                i++;
                return literal();
            }
            if (c == '[' || c == '{') {
                nested();
                return null;
            }
            int from = i;
            while (i < s.length() && s.charAt(i) != '\n' && s.charAt(i) != '\r' && s.charAt(i) != '#' && s.charAt(i) != ',') {
                i++;
            }
            String v = s.substring(from, i).trim();
            if (v.isEmpty()) {
                throw bad("expected a value");
            }
            return v;
        }

        /** An array or inline table, to its matching close, stepping over the strings inside it. */
        private void nested() {
            int depth = 0;
            while (i < s.length()) {
                char c = s.charAt(i);
                if (c == '[' || c == '{') {
                    depth++;
                    i++;
                } else if (c == ']' || c == '}') {
                    depth--;
                    i++;
                    if (depth == 0) {
                        return;
                    }
                } else if (s.startsWith("\"\"\"", i)) {
                    i += 3;
                    multiBasic();
                } else if (s.startsWith("'''", i)) {
                    i += 3;
                    multiLiteral();
                } else if (c == '"') {
                    i++;
                    basic();
                } else if (c == '\'') {
                    i++;
                    literal();
                } else if (c == '#') {
                    while (i < s.length() && s.charAt(i) != '\n') {
                        i++;
                    }
                } else {
                    i++;
                }
            }
            throw bad("an array or table is not closed");
        }

        private String basic() {
            StringBuilder b = new StringBuilder();
            while (i < s.length()) {
                char c = s.charAt(i++);
                if (c == '"') {
                    return b.toString();
                }
                if (c == '\n') {
                    break;
                }
                if (c == '\\') {
                    escape(b);
                } else {
                    b.append(c);
                }
            }
            throw bad("a string is not closed");
        }

        private String literal() {
            int from = i;
            while (i < s.length()) {
                char c = s.charAt(i);
                if (c == '\'') {
                    return s.substring(from, i++);
                }
                if (c == '\n') {
                    break;
                }
                i++;
            }
            throw bad("a string is not closed");
        }

        private String multiBasic() {
            StringBuilder b = new StringBuilder();
            if (s.startsWith("\r\n", i)) {
                i += 2;
            } else if (i < s.length() && s.charAt(i) == '\n') {
                i++;
            }
            while (i < s.length()) {
                if (s.startsWith("\"\"\"", i)) {
                    i += 3;
                    while (i < s.length() && s.charAt(i) == '"') { // up to two quotes may end the text itself
                        b.append('"');
                        i++;
                    }
                    return b.toString();
                }
                char c = s.charAt(i++);
                if (c == '\\') {
                    if (i < s.length() && (s.charAt(i) == '\n' || s.charAt(i) == '\r' || s.charAt(i) == ' ' || s.charAt(i) == '\t')) {
                        while (i < s.length() && Character.isWhitespace(s.charAt(i))) { // a line-ending backslash
                            i++;
                        }
                    } else {
                        escape(b);
                    }
                } else {
                    b.append(c);
                }
            }
            throw bad("a multi-line string is not closed");
        }

        private String multiLiteral() {
            if (s.startsWith("\r\n", i)) {
                i += 2;
            } else if (i < s.length() && s.charAt(i) == '\n') {
                i++;
            }
            int end = s.indexOf("'''", i);
            if (end < 0) {
                throw bad("a multi-line string is not closed");
            }
            while (end + 3 < s.length() && s.charAt(end + 3) == '\'') {
                end++;
            }
            String v = s.substring(i, end);
            i = end + 3;
            return v;
        }

        private void escape(StringBuilder b) {
            if (i >= s.length()) {
                throw bad("a string is not closed");
            }
            char e = s.charAt(i++);
            switch (e) {
                case 'b' -> b.append('\b');
                case 't' -> b.append('\t');
                case 'n' -> b.append('\n');
                case 'f' -> b.append('\f');
                case 'r' -> b.append('\r');
                case '"' -> b.append('"');
                case '\\' -> b.append('\\');
                case 'u', 'U' -> {
                    int n = e == 'u' ? 4 : 8;
                    if (i + n > s.length()) {
                        throw bad("a broken \\" + e + " escape");
                    }
                    try {
                        b.appendCodePoint(Integer.parseInt(s.substring(i, i + n), 16));
                    } catch (IllegalArgumentException x) {
                        throw bad("a broken \\" + e + " escape");
                    }
                    i += n;
                }
                default -> throw bad("an unknown escape \\" + e);
            }
        }

        private IllegalArgumentException bad(String what) {
            int line = 1;
            for (int k = 0; k < Math.min(i, s.length()); k++) {
                if (s.charAt(k) == '\n') {
                    line++;
                }
            }
            return new IllegalArgumentException(what + " on line " + line);
        }
    }
}
