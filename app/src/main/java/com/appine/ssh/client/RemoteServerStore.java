package com.appine.ssh.client;

import android.content.Context;
import android.util.AtomicFile;
import android.util.Log;

import com.appine.ssh.server.SshServerSecrets;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.File;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.List;

/** Whole SSH connection archive, encrypted and stored outside Android backup. */
public final class RemoteServerStore {
    private static final String TAG = "AppineSshClient";
    private static final int MAX_BYTES = 2 * 1024 * 1024;

    private static volatile RemoteServerStore instance;

    private final AtomicFile file;
    private final SshServerSecrets secrets = new SshServerSecrets();
    private final List<Entry> entries = new ArrayList<>();
    private String error;

    private static final class Entry {
        final RemoteServer server;
        final SshCredentials credentials;

        Entry(RemoteServer server, SshCredentials credentials) {
            this.server = server;
            this.credentials = credentials;
        }
    }

    private RemoteServerStore(Context context) {
        file = new AtomicFile(new File(context.getApplicationContext().getNoBackupFilesDir(),
                "remote-servers.enc"));
        load();
    }

    public static RemoteServerStore get(Context context) {
        if (instance == null) {
            synchronized (RemoteServerStore.class) {
                if (instance == null) instance = new RemoteServerStore(context);
            }
        }
        return instance;
    }

    public synchronized String error() {
        return error;
    }

    public synchronized List<RemoteServer> servers() {
        List<RemoteServer> result = new ArrayList<>();
        for (Entry entry : entries) result.add(entry.server);
        Collections.sort(result, new Comparator<RemoteServer>() {
            @Override
            public int compare(RemoteServer a, RemoteServer b) {
                return a.name.compareToIgnoreCase(b.name);
            }
        });
        return result;
    }

    public synchronized RemoteServer server(String id) {
        for (Entry entry : entries) if (entry.server.id.equals(id)) return entry.server;
        return null;
    }

    public synchronized SshCredentials credentials(String id) {
        for (Entry entry : entries) if (entry.server.id.equals(id)) return entry.credentials;
        return null;
    }

    /** Saves a profile; returns null on success, otherwise a validation error. */
    public synchronized String save(RemoteServer server, SshCredentials credentials) {
        String validation = server.validationError();
        if (validation != null) return validation;
        if (server.fingerprint == null || !server.fingerprint.startsWith("SHA256:")) {
            return "请先验证服务器主机指纹";
        }
        if (credentials == null || credentials.secret.trim().isEmpty()) {
            return "请输入密码或私钥";
        }
        List<Entry> next = new ArrayList<>();
        for (Entry entry : entries) {
            if (!entry.server.id.equals(server.id)) next.add(entry);
        }
        next.add(new Entry(server, credentials));
        String writeError = write(next);
        if (writeError == null) {
            entries.clear();
            entries.addAll(next);
            error = null;
        }
        return writeError;
    }

    public synchronized String remove(String id) {
        List<Entry> next = new ArrayList<>();
        for (Entry entry : entries) if (!entry.server.id.equals(id)) next.add(entry);
        String writeError = write(next);
        if (writeError == null) {
            entries.clear();
            entries.addAll(next);
            error = null;
        }
        return writeError;
    }

    private void load() {
        if (!file.getBaseFile().exists()) return;
        try (InputStream input = file.openRead()) {
            java.io.ByteArrayOutputStream buffer = new java.io.ByteArrayOutputStream();
            byte[] chunk = new byte[8192];
            int read;
            while ((read = input.read(chunk)) >= 0) {
                if (buffer.size() + read > MAX_BYTES) {
                    throw new IllegalStateException("连接存档超过大小上限");
                }
                buffer.write(chunk, 0, read);
            }
            String encrypted = new String(buffer.toByteArray(), StandardCharsets.UTF_8);
            String plain = secrets.decrypt(encrypted);
            if (plain == null) throw new IllegalStateException("无法解密 SSH 连接档案");
            JSONObject root = new JSONObject(plain);
            JSONArray array = root.optJSONArray("entries");
            if (array != null) {
                for (int i = 0; i < array.length(); i++) {
                    JSONObject item = array.optJSONObject(i);
                    if (item == null) continue;
                    try {
                        RemoteServer server = decodeServer(item.getJSONObject("server"));
                        JSONObject credential = item.optJSONObject("credentials");
                        SshCredentials credentials = new SshCredentials(
                                credential == null ? "" : credential.optString("secret"),
                                credential == null ? "" : credential.optString("passphrase"));
                        String validation = server.validationError();
                        if (validation == null && !server.fingerprint.startsWith("SHA256:")) {
                            validation = "连接档案缺少主机指纹";
                        }
                        if (validation == null) entries.add(new Entry(server, credentials));
                    } catch (Throwable failure) {
                        Log.w(TAG, "Skipping malformed SSH profile", failure);
                    }
                }
            }
        } catch (Throwable failure) {
            Log.w(TAG, "Cannot read SSH archive", failure);
            error = "SSH 连接档案不可用，请删除后重新添加";
        }
    }

    private String write(List<Entry> next) {
        try {
            JSONArray array = new JSONArray();
            for (Entry entry : next) {
                JSONObject item = new JSONObject();
                item.put("server", encodeServer(entry.server));
                JSONObject credential = new JSONObject();
                credential.put("secret", entry.credentials.secret);
                credential.put("passphrase", entry.credentials.passphrase);
                item.put("credentials", credential);
                array.put(item);
            }
            JSONObject root = new JSONObject();
            root.put("entries", array);
            String encrypted = secrets.encrypt(root.toString());
            byte[] bytes = encrypted.getBytes(StandardCharsets.UTF_8);
            if (bytes.length > MAX_BYTES) return "连接存档超过大小上限";
            java.io.FileOutputStream output = file.startWrite();
            try {
                output.write(bytes);
                file.finishWrite(output);
            } catch (Throwable failure) {
                file.failWrite(output);
                throw failure;
            }
            return null;
        } catch (Throwable failure) {
            Log.e(TAG, "Cannot write SSH archive", failure);
            return "无法写入 SSH 连接档案";
        }
    }

    private static JSONObject encodeServer(RemoteServer server) throws Exception {
        JSONObject object = new JSONObject();
        object.put("id", server.id);
        object.put("name", server.name);
        object.put("host", server.host);
        object.put("port", server.port);
        object.put("username", server.username);
        object.put("authentication", server.authentication.name());
        object.put("workspace", server.workspace);
        object.put("fingerprint", server.fingerprint);
        return object;
    }

    private static RemoteServer decodeServer(JSONObject object) throws Exception {
        return new RemoteServer(
                object.getString("id"),
                object.optString("name"),
                object.optString("host"),
                object.optInt("port", 22),
                object.optString("username"),
                RemoteServer.Authentication.valueOf(object.optString("authentication", "PASSWORD")),
                object.optString("workspace"),
                object.optString("fingerprint"));
    }
}
