package com.appine.environment;

import android.content.Context;
import android.util.Base64;
import android.util.Log;

import com.appine.core.PRootEngine;

import java.io.BufferedReader;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import java.util.regex.Pattern;

/**
 * Reads/writes user environment variables in the Ubuntu rootfs, like TaiXu:
 * /etc/profile.d/zz-appine-user-env.sh is the source of truth (600, atomic writes).
 */
public final class EnvironmentVariableStore {
    private static final String TAG = "AppineEnv";
    private static final String PROFILE_DIR = "etc/profile.d";
    private static final String PROFILE_NAME = "zz-appine-user-env.sh";
    private static final String TEMP_NAME = PROFILE_NAME + ".tmp";
    private static final String RECORD_PREFIX = "# APPINE_ENV_V1|";
    private static final String HEADER =
            "# Managed by Appine. Changes made here are reflected in Settings.";
    private static final Pattern KEY_PATTERN = Pattern.compile("^[A-Z_][A-Z0-9_]*$");
    private static final String[] RESERVED = {
            "HOME", "PATH", "TERM", "PS1", "DEBIAN_FRONTEND", "CI", "NONINTERACTIVE",
            "LD_LIBRARY_PATH", "PROOT_LOADER", "PROOT_TMP_DIR", "TMPDIR", "USER",
            "LANG", "LC_ALL", "GODEBUG", "SSL_CERT_FILE", "SSL_CERT_DIR"
    };

    private static volatile EnvironmentVariableStore instance;

    private final File rootfsDir;

    private EnvironmentVariableStore(Context context) {
        rootfsDir = new PRootEngine(context.getApplicationContext()).getRootfsDir();
    }

    public static EnvironmentVariableStore get(Context context) {
        if (instance == null) {
            synchronized (EnvironmentVariableStore.class) {
                if (instance == null) instance = new EnvironmentVariableStore(context);
            }
        }
        return instance;
    }

    public boolean hasRootfs() {
        return new File(rootfsDir, PROFILE_DIR).isDirectory()
                || new File(rootfsDir, "etc").isDirectory();
    }

    public String profilePath() {
        return new File(new File(rootfsDir, PROFILE_DIR), PROFILE_NAME).getAbsolutePath();
    }

    public synchronized List<EnvironmentVariable> list() {
        File file = profileFile();
        if (!file.isFile()) return new ArrayList<>();
        List<EnvironmentVariable> result = new ArrayList<>();
        try (BufferedReader reader = new BufferedReader(
                new InputStreamReader(new FileInputStream(file), StandardCharsets.UTF_8))) {
            String line;
            while ((line = reader.readLine()) != null) {
                if (!line.startsWith(RECORD_PREFIX)) continue;
                String[] fields = line.substring(RECORD_PREFIX.length()).split("\\|", -1);
                if (fields.length != 5) continue;
                String id = fields[0];
                String key = fields[1];
                if (id.isEmpty() || !KEY_PATTERN.matcher(key).matches()) continue;
                try {
                    result.add(new EnvironmentVariable(
                            id, key, decode(fields[2]), decode(fields[3]),
                            parseLong(fields[4])));
                } catch (Throwable failure) {
                    Log.w(TAG, "Skipping malformed environment record", failure);
                }
            }
        } catch (Throwable failure) {
            Log.w(TAG, "Cannot read environment profile", failure);
        }
        Collections.sort(result, new Comparator<EnvironmentVariable>() {
            @Override
            public int compare(EnvironmentVariable a, EnvironmentVariable b) {
                return a.key.compareTo(b.key);
            }
        });
        List<EnvironmentVariable> distinct = new ArrayList<>();
        List<String> seen = new ArrayList<>();
        for (EnvironmentVariable variable : result) {
            if (!seen.contains(variable.key)) {
                seen.add(variable.key);
                distinct.add(variable);
            }
        }
        return distinct;
    }

    public synchronized Map<String, String> values() {
        Map<String, String> result = new LinkedHashMap<>();
        for (EnvironmentVariable variable : list()) {
            result.put(variable.key, variable.value);
        }
        return result;
    }

    /** Adds a variable; returns null on success, otherwise a human-readable error. */
    public synchronized String add(String key, String value, String note) {
        if (!hasRootfs()) return "Ubuntu 还没有安装";
        String normalized;
        try {
            normalized = normalizeKey(key);
        } catch (IllegalArgumentException failure) {
            return failure.getMessage();
        }
        String validated = validateValue(value, false);
        if (validated != null) return validated;
        List<EnvironmentVariable> records = list();
        for (EnvironmentVariable record : records) {
            if (record.key.equals(normalized)) return "环境变量 " + normalized + " 已存在";
        }
        records.add(new EnvironmentVariable(UUID.randomUUID().toString(), normalized,
                value, note == null ? "" : note.trim(), System.currentTimeMillis()));
        return write(records);
    }

    /** Updates a variable; an empty value keeps the existing value, like TaiXu. */
    public synchronized String update(String id, String key, String value, String note) {
        if (!hasRootfs()) return "Ubuntu 还没有安装";
        String normalized;
        try {
            normalized = normalizeKey(key);
        } catch (IllegalArgumentException failure) {
            return failure.getMessage();
        }
        List<EnvironmentVariable> records = list();
        EnvironmentVariable current = null;
        for (EnvironmentVariable record : records) {
            if (record.id.equals(id)) {
                current = record;
                break;
            }
        }
        if (current == null) return "环境变量不存在";
        for (EnvironmentVariable record : records) {
            if (!record.id.equals(id) && record.key.equals(normalized)) {
                return "环境变量 " + normalized + " 已存在";
            }
        }
        String newValue = value == null || value.isEmpty() ? current.value : value;
        String validated = validateValue(newValue, false);
        if (validated != null) return validated;
        List<EnvironmentVariable> updated = new ArrayList<>();
        for (EnvironmentVariable record : records) {
            if (record.id.equals(id)) {
                updated.add(new EnvironmentVariable(record.id, normalized, newValue,
                        note == null ? "" : note.trim(), record.createdAt));
            } else {
                updated.add(record);
            }
        }
        return write(updated);
    }

    public synchronized String delete(String id) {
        if (!hasRootfs()) return "Ubuntu 还没有安装";
        List<EnvironmentVariable> records = list();
        boolean found = false;
        List<EnvironmentVariable> updated = new ArrayList<>();
        for (EnvironmentVariable record : records) {
            if (record.id.equals(id)) found = true;
            else updated.add(record);
        }
        if (!found) return "环境变量不存在";
        return write(updated);
    }

    private String write(List<EnvironmentVariable> records) {
        File dir = new File(rootfsDir, PROFILE_DIR);
        if (!dir.exists() && !dir.mkdirs()) return "无法创建 /etc/profile.d";
        File target = profileFile();
        File temp = new File(dir, TEMP_NAME);
        try {
            StringBuilder content = new StringBuilder(HEADER).append('\n');
            Collections.sort(records, new Comparator<EnvironmentVariable>() {
                @Override
                public int compare(EnvironmentVariable a, EnvironmentVariable b) {
                    return a.key.compareTo(b.key);
                }
            });
            for (EnvironmentVariable record : records) {
                content.append(RECORD_PREFIX)
                        .append(record.id).append('|')
                        .append(record.key).append('|')
                        .append(encode(record.value)).append('|')
                        .append(encode(record.note)).append('|')
                        .append(record.createdAt).append('\n')
                        .append("export ").append(record.key).append('=')
                        .append(shellQuote(record.value)).append('\n');
            }
            try (FileOutputStream output = new FileOutputStream(temp)) {
                output.write(content.toString().getBytes(StandardCharsets.UTF_8));
                output.getFD().sync();
            }
            temp.setReadable(true, true);
            temp.setWritable(true, true);
            temp.setExecutable(false, false);
            if (target.exists() && !target.delete()) return "无法替换环境变量文件";
            if (!temp.renameTo(target)) return "无法写入环境变量文件";
            target.setReadable(true, true);
            target.setWritable(true, true);
            target.setExecutable(false, false);
            return null;
        } catch (Throwable failure) {
            Log.e(TAG, "Cannot write environment profile", failure);
            return "无法写入环境变量文件：" + (failure.getMessage() == null
                    ? failure.toString() : failure.getMessage());
        } finally {
            if (temp.exists()) temp.delete();
        }
    }

    private File profileFile() {
        return new File(new File(rootfsDir, PROFILE_DIR), PROFILE_NAME);
    }

    private String normalizeKey(String key) {
        String normalized = key == null ? "" : key.trim().toUpperCase(Locale.ROOT);
        if (!KEY_PATTERN.matcher(normalized).matches()) {
            throw new IllegalArgumentException("环境变量名称格式不正确");
        }
        for (String reserved : RESERVED) {
            if (reserved.equals(normalized)) {
                throw new IllegalArgumentException(normalized + " 是运行时保留变量，不能修改");
            }
        }
        if (normalized.startsWith("APPINE_") || normalized.startsWith("ANDROID_")) {
            throw new IllegalArgumentException(normalized + " 是运行时保留变量，不能修改");
        }
        return normalized;
    }

    private String validateValue(String value, boolean allowEmpty) {
        if (!allowEmpty && (value == null || value.isEmpty())) return "环境变量值不能为空";
        if (value != null && (value.indexOf('\u0000') >= 0 || value.indexOf('\n') >= 0
                || value.indexOf('\r') >= 0)) {
            return "环境变量值不能包含换行或 NUL 字符";
        }
        return null;
    }

    private static String shellQuote(String value) {
        return "'" + (value == null ? "" : value.replace("'", "'\\''")) + "'";
    }

    private static String encode(String value) {
        if (value == null || value.isEmpty()) return "-";
        return Base64.encodeToString(value.getBytes(StandardCharsets.UTF_8),
                Base64.URL_SAFE | Base64.NO_WRAP | Base64.NO_PADDING);
    }

    private static String decode(String value) {
        if (value == null || value.isEmpty() || "-".equals(value)) return "";
        return new String(Base64.decode(value, Base64.URL_SAFE | Base64.NO_WRAP),
                StandardCharsets.UTF_8);
    }

    private static long parseLong(String value) {
        try { return Long.parseLong(value); } catch (Throwable ignored) { return 0L; }
    }
}
