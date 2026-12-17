package com.mrgregles.bsp_staff_panel.act;

import java.io.BufferedInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.net.Socket;
import java.nio.charset.StandardCharsets;

/** PUBLISH one message on Redis (a connection per message: actions are few), as RESP2 over a plain socket. */
public final class RedisSender {
    private final String host, user, password;
    private final int port;

    public RedisSender(String host, int port, String user, String password) {
        this.host = host;
        this.port = port;
        this.user = user;
        this.password = password;
    }

    /** @return how many subscribers took it (Redis' answer to PUBLISH), or -1 when Redis did not say */
    public synchronized long publish(String channel, String message) throws IOException {
        try (Socket s = new Socket()) {
            s.connect(new InetSocketAddress(host, port), 3000);
            s.setSoTimeout(5000);
            InputStream in = new BufferedInputStream(s.getInputStream());
            OutputStream out = s.getOutputStream();
            if (!password.isEmpty()) {
                command(out, user.isEmpty() ? new String[]{"AUTH", password} : new String[]{"AUTH", user, password});
                check(in);
            }
            command(out, "PUBLISH", channel, message);
            String n = check(in);
            try {
                return Long.parseLong(n.trim());
            } catch (NumberFormatException e) {
                return -1L;
            }
        }
    }

    /** GET one key (the proxy's access state, VA-SU1): its text, or null when it does not exist. */
    public String get(String key) throws IOException { // its own connection: never waits behind an action's publish (audit)
        try (Socket s = new Socket()) {
            s.connect(new InetSocketAddress(host, port), 3000);
            s.setSoTimeout(5000);
            InputStream in = new BufferedInputStream(s.getInputStream());
            OutputStream out = s.getOutputStream();
            if (!password.isEmpty()) {
                command(out, user.isEmpty() ? new String[]{"AUTH", password} : new String[]{"AUTH", user, password});
                check(in);
            }
            command(out, "GET", key);
            int first = in.read();
            String head = line(in);
            if (first == '-') {
                throw new IOException("Redis: " + head + (head.startsWith("NOPERM") ? " (the Redis user needs to read the key " + key + ")" : ""));
            }
            if (first != '$') {
                throw new IOException(first == -1 ? "Redis closed the connection" : "not an answer to GET");
            }
            int n = Integer.parseInt(head);
            if (n < 0) {
                return null;
            }
            if (n > 4 * 1024 * 1024) {
                throw new IOException("the key holds " + n + " bytes, over the panel's limit");
            }
            byte[] data = in.readNBytes(n);
            if (data.length != n) {
                throw new IOException("Redis closed the connection");
            }
            return new String(data, StandardCharsets.UTF_8);
        }
    }

    private static String line(InputStream in) throws IOException {
        StringBuilder b = new StringBuilder();
        int c;
        while ((c = in.read()) != -1 && c != '\r') {
            b.append((char) c);
        }
        in.read();
        return b.toString();
    }

    private static void command(OutputStream out, String... args) throws IOException {
        ByteArrayOutputStream b = new ByteArrayOutputStream();
        b.write(("*" + args.length + "\r\n").getBytes(StandardCharsets.US_ASCII));
        for (String a : args) {
            byte[] bytes = a.getBytes(StandardCharsets.UTF_8);
            b.write(("$" + bytes.length + "\r\n").getBytes(StandardCharsets.US_ASCII));
            b.write(bytes);
            b.write("\r\n".getBytes(StandardCharsets.US_ASCII));
        }
        out.write(b.toByteArray());
        out.flush();
    }

    private static String check(InputStream in) throws IOException {
        int first = in.read();
        StringBuilder line = new StringBuilder();
        int c;
        while ((c = in.read()) != -1 && c != '\r') {
            line.append((char) c);
        }
        in.read();
        if (first == '-') {
            throw new IOException("Redis: " + line);
        }
        if (first == -1) {
            throw new IOException("Redis closed the connection");
        }
        return line.toString();
    }
}
