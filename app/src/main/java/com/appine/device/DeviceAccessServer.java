package com.appine.device;

import android.content.Context;
import android.util.Log;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.util.HashMap;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * Loopback HTTP bridge used by the terminal scripts appine-device / rish / android-su.
 * It only listens on 127.0.0.1 and requires the random token written to /app/.appine/device-access.
 */
public final class DeviceAccessServer {
    private static final String TAG = "AppineDeviceServer";
    private static ServerSocket server;
    private static ExecutorService workers;
    private static String token;
    private static int port;

    private DeviceAccessServer() {
    }

    public static synchronized void start(Context context) {
        if (server != null) return;
        Context app = context.getApplicationContext();
        try {
            token = UUID.randomUUID().toString().replace("-", "");
            server = new ServerSocket(0, 8, InetAddress.getByName("127.0.0.1"));
            port = server.getLocalPort();
            workers = Executors.newFixedThreadPool(2);
            writeConfig(app);
            writeScripts(app);
            DeviceAccess.init(app);
            Thread accept = new Thread(() -> acceptLoop(app), "appine-device-server");
            accept.setDaemon(true);
            accept.start();
            Log.i(TAG, "device access bridge on 127.0.0.1:" + port + " token=" + token);
        } catch (Throwable failure) {
            Log.e(TAG, "Unable to start device access bridge", failure);
            stop();
        }
    }

    public static synchronized void stop() {
        try { if (server != null) server.close(); } catch (Throwable ignored) {}
        server = null;
        if (workers != null) workers.shutdownNow();
        workers = null;
    }

    private static void acceptLoop(Context context) {
        while (true) {
            ServerSocket current = server;
            if (current == null || current.isClosed()) return;
            try {
                Socket socket = current.accept();
                if (workers != null) workers.execute(() -> handle(context, socket));
            } catch (Throwable failure) {
                if (server == null || server.isClosed()) return;
                Log.w(TAG, "accept failed", failure);
            }
        }
    }

    private static void handle(Context context, Socket socket) {
        try (Socket client = socket) {
            client.setSoTimeout(30_000);
            InputStream input = client.getInputStream();
            Map<String, String> headers = readHeaders(input);
            if (headers == null) return;
            if (!token.equals(headers.get("x-token"))) {
                respond(client.getOutputStream(), 401, -1, "bad token");
                return;
            }
            int length = 0;
            try { length = Integer.parseInt(headers.getOrDefault("content-length", "0")); }
            catch (Throwable ignored) {}
            byte[] body = new byte[Math.max(0, Math.min(length, 1024 * 1024))];
            int offset = 0;
            while (offset < body.length) {
                int read = input.read(body, offset, body.length - offset);
                if (read < 0) break;
                offset += read;
            }
            String command = new String(body, 0, offset, StandardCharsets.UTF_8);
            String requested = headers.getOrDefault("x-mode", "auto");
            DeviceAccess.Mode mode;
            if ("shizuku".equals(requested)) mode = DeviceAccess.Mode.SHIZUKU;
            else if ("root".equals(requested)) mode = DeviceAccess.Mode.ROOT;
            else if ("adb".equals(requested)) mode = DeviceAccess.Mode.ADB;
            else mode = DeviceAccess.getMode();
            DeviceAccess.Result result = DeviceAccess.shell(context, command, 300, mode);
            respond(client.getOutputStream(), 200, result.exitCode, result.output);
        } catch (Throwable failure) {
            Log.w(TAG, "request failed", failure);
        }
    }

    /**
     * Reads the request line and headers byte by byte so the body stays untouched in the
     * stream. A BufferedReader would swallow the body while filling its buffer, and the raw
     * read below would then block until the socket times out — which made every non-empty
     * command fail with "cannot reach Appine (curl 52)".
     */
    private static Map<String, String> readHeaders(InputStream input) throws Exception {
        Map<String, String> headers = new HashMap<>();
        if (readLine(input) == null) return null;
        String line;
        while ((line = readLine(input)) != null && !line.isEmpty()) {
            int index = line.indexOf(':');
            if (index > 0) {
                headers.put(line.substring(0, index).trim().toLowerCase(Locale.ROOT),
                        line.substring(index + 1).trim());
            }
        }
        return headers;
    }

    /** Reads one CRLF (or LF) terminated line as UTF-8 bytes; returns null at end of stream. */
    private static String readLine(InputStream input) throws Exception {
        ByteArrayOutputStream line = new ByteArrayOutputStream();
        int value;
        while ((value = input.read()) >= 0) {
            if (value == '\n') break;
            if (value != '\r') line.write(value);
        }
        if (value < 0 && line.size() == 0) return null;
        return line.toString(StandardCharsets.UTF_8.name());
    }

    private static void respond(OutputStream output, int status, int exitCode, String body) throws Exception {
        byte[] bytes = (body == null ? "" : body).getBytes(StandardCharsets.UTF_8);
        String reason = status == 200 ? "OK" : status == 401 ? "Unauthorized" : "Error";
        String head = "HTTP/1.1 " + status + " " + reason + "\r\n"
                + "Content-Type: text/plain; charset=utf-8\r\n"
                + "X-Exit-Code: " + exitCode + "\r\n"
                + "Content-Length: " + bytes.length + "\r\n"
                + "Connection: close\r\n\r\n";
        output.write(head.getBytes(StandardCharsets.UTF_8));
        output.write(bytes);
        output.flush();
    }

    private static void writeConfig(Context context) throws Exception {
        File dir = new File(context.getFilesDir(), ".appine");
        dir.mkdirs();
        File target = new File(dir, "device-access");
        String text = "# Appine device access; rewritten on every start.\n"
                + "PORT=" + port + "\n"
                + "TOKEN=" + token + "\n";
        writeAtomic(target, text, false);
    }

    private static void writeScripts(Context context) throws Exception {
        File bin = new File(context.getFilesDir(), "bin");
        bin.mkdirs();
        writeAtomic(new File(bin, "appine-device"), script("auto"), true);
        writeAtomic(new File(bin, "rish"), script("shizuku"), true);
        writeAtomic(new File(bin, "android-su"), script("root"), true);
    }

    private static String script(String mode) {
        String name = "root".equals(mode) ? "android-su" : "shizuku".equals(mode) ? "rish" : "appine-device";
        return "#!/bin/sh\n"
                + "# " + name + " - Appine device access (" + mode + ").\n"
                + "CONF=/app/.appine/device-access\n"
                + "if [ ! -r \"$CONF\" ]; then echo \"" + name + ": Appine is not running\" >&2; exit 1; fi\n"
                + ". \"$CONF\"\n"
                + "if [ -z \"$PORT\" ] || [ -z \"$TOKEN\" ]; then echo \"" + name + ": config incomplete\" >&2; exit 1; fi\n"
                + "if [ \"$1\" = \"-c\" ]; then shift; CMD=\"$1\"; else CMD=\"$*\"; fi\n"
                + "if [ -z \"$CMD\" ]; then echo \"usage: " + name + " [-c] command\" >&2; exit 2; fi\n"
                + "H=$(mktemp); B=$(mktemp)\n"
                + "curl -sS -D \"$H\" -o \"$B\" -X POST -H \"X-Token: $TOKEN\" -H \"X-Mode: " + mode + "\" "
                + "--data-binary \"$CMD\" \"http://127.0.0.1:$PORT/exec\"\n"
                + "RC=$?\n"
                + "if [ $RC -ne 0 ]; then echo \"" + name + ": cannot reach Appine (curl $RC)\" >&2; rm -f \"$H\" \"$B\"; exit 1; fi\n"
                + "CODE=$(sed -n 's/^X-Exit-Code: //p' \"$H\" | tr -d '\\r' | head -n 1)\n"
                + "cat \"$B\"\n"
                + "rm -f \"$H\" \"$B\"\n"
                + "exit \"${CODE:-1}\"\n";
    }

    private static void writeAtomic(File target, String text, boolean executable) throws Exception {
        File parent = target.getParentFile();
        if (parent != null) parent.mkdirs();
        File temp = new File(parent, "." + target.getName() + ".tmp");
        try (FileOutputStream output = new FileOutputStream(temp)) {
            output.write(text.getBytes(StandardCharsets.UTF_8));
        }
        if (executable) temp.setExecutable(true, false);
        if (target.exists() && !target.delete()) throw new IllegalStateException("无法替换 " + target);
        if (!temp.renameTo(target)) throw new IllegalStateException("无法写入 " + target);
    }
}
