package ru.q05local.keyprobe;

import java.io.*;
import java.net.*;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.Base64;
import java.util.concurrent.TimeUnit;

/** One-way, fixed vocabulary. No Android commands are accepted from the display. */
final class BadgeLink {
    private static final String HOST = "192.168.100.110", PANEL = "192.168.100.1";
    private static final int PORT = 18763;
    private static volatile BadgeLink active;
    private volatile ServerSocket listener;
    private volatile Socket peer;
    private volatile boolean connected;
    private volatile String status = "ожидание";
    private String pending;
    private long since;

    static synchronized void start() {
        if (active != null) return;
        BadgeLink link = new BadgeLink();
        active = link;
        new Thread(link::run, "q05-badge").start();
    }

    static synchronized void stop() {
        BadgeLink link = active;
        active = null;
        if (link != null) {
            synchronized (link) { link.notifyAll(); }
            close(link.listener);
            close(link.peer);
        }
    }

    private static void close(Closeable c) {
        if (c != null) try { c.close(); } catch (IOException ignored) {}
    }

    static String status() {
        BadgeLink link = active;
        return link == null ? "выключен" : link.status;
    }

    static void show(String label) {
        BadgeLink link = active;
        String code = encode(label);
        if (link == null || code == null) return;
        synchronized (link) {
            if (!link.connected) return;
            link.pending = code;
            link.since = System.nanoTime();
            link.notifyAll();
        }
    }

    static String encode(String label) {
        if ("Q05   ·   Проверка".equals(label)) return "test:1";
        for (int i = 0; i < WheelPolicy.LABEL.length; i++)
            if (WheelPolicy.LABEL[i].equals(label)) return "mode:" + i;
        for (int i = 1; i <= 8; i++)
            if (("Обдув · " + i).equals(label)) return "fan:" + i;
        for (int i = 35; i <= 65; i++)
            if (("Климат   " + i / 2f + " °C").equals(label)) return "temp:" + i;
        return null;
    }

    private void run() {
        while (active == this) {
            try (ServerSocket server = new ServerSocket()) {
                listener = server;
                server.setReuseAddress(true);
                server.bind(new InetSocketAddress(HOST, PORT), 1);
                server.setSoTimeout(3000);
                while (active == this) {
                    status = "ожидание панели";
                    try (Socket client = server.accept()) {
                        peer = client;
                        if (active != this || !PANEL.equals(client.getInetAddress().getHostAddress())) continue;
                        client.setSoTimeout(2500);
                        client.setTcpNoDelay(true);
                        serve(client);
                    } catch (IOException ignored) {
                        // A reconnect always starts with an empty queue.
                    } finally {
                        synchronized (this) { connected = false; pending = null; }
                        peer = null;
                    }
                }
            } catch (IOException | RuntimeException e) {
                status = "нет связи · " + e.getClass().getSimpleName();
                try { Thread.sleep(5000); } catch (InterruptedException ex) { return; }
            }
        }
    }

    static String acceptKey(String request) throws IOException {
        if (!request.startsWith("GET /wheel-v1 HTTP/1.1\r\n")) throw new IOException();
        String key = null;
        boolean upgrade = false;
        for (String line : request.split("\r\n")) {
            int colon = line.indexOf(':');
            if (colon <= 0) continue;
            String name = line.substring(0, colon), value = line.substring(colon + 1).trim();
            if (name.equalsIgnoreCase("Sec-WebSocket-Key")) key = value;
            if (name.equalsIgnoreCase("Upgrade")) upgrade = "websocket".equalsIgnoreCase(value);
        }
        if (!upgrade || key == null || !key.matches("[a-zA-Z0-9+/]{22}==")) throw new IOException();
        try {
            return Base64.getEncoder().encodeToString(MessageDigest.getInstance("SHA-1")
                    .digest((key + "258EAFA5-E914-47DA-95CA-C5AB0DC85B11").getBytes(StandardCharsets.US_ASCII)));
        } catch (java.security.NoSuchAlgorithmException e) { throw new IOException(e); }
    }

    private void serve(Socket client) throws IOException {
        InputStream in = new BufferedInputStream(client.getInputStream());
        StringBuilder request = new StringBuilder();
        while (request.length() < 4096) {
            int ch = in.read();
            if (ch < 0) return;
            request.append((char) ch);
            if (ch == 10 && request.toString().endsWith("\r\n\r\n")) break;
        }
        if (request.length() >= 4096) return;
        OutputStream out = client.getOutputStream();
        out.write(("HTTP/1.1 101 Switching Protocols\r\nUpgrade: websocket\r\nConnection: Upgrade\r\n"
                + "Sec-WebSocket-Accept: " + acceptKey(request.toString()) + "\r\n\r\n")
                .getBytes(StandardCharsets.US_ASCII));
        out.flush();
        connected = true;
        status = "панель подключена";
        long last = System.nanoTime();
        while (active == this) {
            String message;
            synchronized (this) {
                if (pending == null) {
                    try { wait(500); } catch (InterruptedException e) { return; }
                }
                long now = System.nanoTime();
                message = now - since < TimeUnit.MILLISECONDS.toNanos(800) ? pending : null;
                pending = null;
                if (message == null && now - last >= TimeUnit.SECONDS.toNanos(3)) message = "alive";
            }
            if (in.available() > 0 || active != this) return;
            if (message == null) continue;
            byte[] data = message.getBytes(StandardCharsets.US_ASCII);
            out.write(0x81);
            out.write(data.length);
            out.write(data);
            out.flush();
            last = System.nanoTime();
        }
    }
}
