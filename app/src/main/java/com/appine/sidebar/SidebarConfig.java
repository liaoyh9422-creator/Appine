package com.appine.sidebar;

import android.content.Context;

import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;

/**
 * Per-tab configuration for the right sidebar. Each fixed slot reads its own file:
 *
 *   files/tab1.json   files/tab2.json   files/tab3.json
 *
 * The stock content lives in assets/defaults/; the first launch copies it into
 * the app-private directory. UI panels additionally get assets/defaults/ui/*.json.
 *
 * Labels must be 4-6 characters; invalid values fall back per field. Re-reading
 * happens on resume and via the sidebar's FileObserver.
 */
public final class SidebarConfig {
    public static final int TAB_COUNT = 3;
    public static final int MIN_LENGTH = 4;
    public static final int MAX_LENGTH = 6;

    public static final String PANEL_MONITOR = "monitor";
    public static final String PANEL_COMMAND = "command";
    public static final String PANEL_TEXT = "text";
    public static final String PANEL_SCRIPT = "script";
    public static final String PANEL_UI = "ui";
    public static final String PANEL_EMPTY = "empty";

    public static final String[] DEFAULT_LABELS = {"系统监控", "快捷指令", "使用说明"};
    private static final String[] DEFAULT_PANELS = {PANEL_UI, PANEL_UI, PANEL_TEXT};
    private static final String[] DEFAULT_UI_FILES = {"monitor.json", "shortcuts.json", null};
    private static final String[] DEFAULT_ASSETS = {
            "defaults/tabs/tab1.json", "defaults/tabs/tab2.json", "defaults/tabs/tab3.json"};
    private static final String[] DEFAULT_UI_ASSETS = {
            "defaults/ui/monitor.json", "defaults/ui/shortcuts.json", null};

    private static final long[] stamps = {Long.MIN_VALUE, Long.MIN_VALUE, Long.MIN_VALUE};
    private static final String[] paths = new String[TAB_COUNT];
    private static final TabSpec[] cached = new TabSpec[TAB_COUNT];
    private static final String[] defaultJson = new String[TAB_COUNT];

    private SidebarConfig() {
    }

    public static TabSpec[] load(Context context) {
        cacheDefaultJson(context);
        File root = context.getFilesDir();
        File dir = new File(root, "tabs");
        if (!dir.isDirectory() && !dir.mkdirs()) {
            dir = root;
        }
        migrateLegacyRoot(root, dir);
        cleanupLegacy(root);
        TabSpec[] specs = new TabSpec[TAB_COUNT];
        for (int i = 0; i < TAB_COUNT; i++) {
            File file = new File(dir, "tab" + (i + 1) + ".json");
            if (!file.isFile()) writeDefault(context, root, dir, i);
            if (i == 0) migrateLegacyFirstTab(context, root, file);
            specs[i] = readSlot(file, i);
        }
        return specs;
    }

    /** Move tabN.json from the files root into files/tabs (1.0.31-1.0.35 layout). */
    private static void migrateLegacyRoot(File root, File dir) {
        if (root.equals(dir)) return;
        for (int i = 1; i <= TAB_COUNT; i++) {
            File legacy = new File(root, "tab" + i + ".json");
            if (!legacy.isFile()) continue;
            File target = new File(dir, "tab" + i + ".json");
            if (!target.isFile()) legacy.renameTo(target);
        }
    }

    /** Drop config paths that are no longer read (files/sidebar.json, stray root files). */
    private static void cleanupLegacy(File root) {
        File oldFile = new File(root, "sidebar.json");
        if (oldFile.isFile()) oldFile.delete();
        for (int i = 1; i <= TAB_COUNT; i++) {
            File stray = new File(root, "tab" + i + ".json");
            if (stray.isFile()) stray.delete();
        }
    }

    /** App-private directory holding tab1.json .. tab3.json. */
    public static String dir(Context context) {
        return context.getFilesDir().getAbsolutePath();
    }

    private static TabSpec readSlot(File file, int index) {
        long stamp = file.isFile() ? file.lastModified() : -1L;
        String path = file.getAbsolutePath();
        if (cached[index] != null && stamp == stamps[index] && path.equals(paths[index])) {
            return cached[index];
        }

        TabSpec spec = defaults(index);
        if (file.isFile()) {
            try {
                spec = parse(read(file), index);
            } catch (Throwable ignored) {
            }
        }
        cached[index] = spec;
        stamps[index] = stamp;
        paths[index] = path;
        return spec;
    }

    /** In-memory fallback parsed from the stock assets/defaults/tabs/tabN.json. */
    private static TabSpec defaults(int index) {
        TabSpec spec = parseOrNull(defaultJson[index], index);
        if (spec != null) return spec;
        return new TabSpec(DEFAULT_LABELS[index], DEFAULT_PANELS[index], new JSONObject());
    }

    private static TabSpec parse(String text, int index) {
        TabSpec spec = parseOrNull(text, index);
        return spec != null ? spec : defaults(index);
    }

    /** Parses one document; returns null instead of falling back, so defaults can reuse it. */
    private static TabSpec parseOrNull(String text, int index) {
        if (text == null) return null;
        try {
            String trimmed = text.trim();
            if (trimmed.isEmpty()) return null;

            // Shorthand: plain label string or a bare first line.
            if (!trimmed.startsWith("{")) {
                String label = trimmed.startsWith("\"")
                        ? trimmed.substring(1, trimmed.length() - (trimmed.endsWith("\"") ? 1 : 0))
                        : trimmed.split("\\r?\\n")[0];
                label = label.trim();
                return new TabSpec(isValid(label) ? label : DEFAULT_LABELS[index],
                        DEFAULT_PANELS[index], defaults(index).params);
            }

            JSONObject root = new JSONObject(trimmed);
            String label = root.optString("label", "").trim();
            if (!isValid(label)) label = DEFAULT_LABELS[index];

            String panel = root.optString("panel", DEFAULT_PANELS[index]).trim();
            if (!isKnownPanel(panel)) panel = PANEL_EMPTY;

            JSONObject params = root.optJSONObject("params");
            if (params == null) params = new JSONObject();
            if (params.toString().getBytes(StandardCharsets.UTF_8).length > 8192) {
                params = new JSONObject();
            }

            if (PANEL_COMMAND.equals(panel)) {
                String command = params.optString("command", "").trim();
                if (command.isEmpty()) panel = PANEL_EMPTY;
                else if (command.length() > 500) params.put("command", command.substring(0, 500));
            } else if (PANEL_TEXT.equals(panel)) {
                String body = params.optString("text", "");
                if (body.length() > 8000) params.put("text", body.substring(0, 8000));
            }
            return new TabSpec(label, panel, params);
        } catch (Throwable ignored) {
            return null;
        }
    }

    public static boolean isKnownPanel(String panel) {
        return PANEL_MONITOR.equals(panel) || PANEL_COMMAND.equals(panel)
                || PANEL_TEXT.equals(panel) || PANEL_SCRIPT.equals(panel)
                || PANEL_UI.equals(panel) || PANEL_EMPTY.equals(panel);
    }

    /** 4-6 characters, no whitespace or line breaks. */
    public static boolean isValid(String label) {
        if (label == null) return false;
        label = label.trim();
        if (label.isEmpty()) return false;
        for (int i = 0; i < label.length(); ) {
            int cp = label.codePointAt(i);
            if (Character.isWhitespace(cp)) return false;
            i += Character.charCount(cp);
        }
        int count = label.codePointCount(0, label.length());
        return count >= MIN_LENGTH && count <= MAX_LENGTH;
    }

    /** 1.0.31 wrote 文件管理 by default; slot 0 now hosts the system monitor. */
    private static void migrateLegacyFirstTab(Context context, File root, File file) {
        if (!file.isFile()) return;
        try {
            String text = read(file).replace("\r\n", "\n");
            if (!text.equals("{\n  \"label\": \"文件管理\"\n}\n")) return;
            copyAsset(context, DEFAULT_ASSETS[0], file);
            ensureUiFile(context, root, 0);
        } catch (Throwable ignored) {
        }
    }

    private static void writeDefault(Context context, File root, File dir, int index) {
        try {
            if (!dir.isDirectory() && !dir.mkdirs()) return;
            File target = new File(dir, "tab" + (index + 1) + ".json");
            if (target.exists()) return;
            copyAsset(context, DEFAULT_ASSETS[index], target);
            if (DEFAULT_UI_FILES[index] != null) ensureUiFile(context, root, index);
        } catch (Throwable ignored) {
        }
    }

    /** Copy a stock UI file when the matching default tab config is generated. */
    private static void ensureUiFile(Context context, File root, int index) {
        File dir = new File(root, "ui");
        File target = new File(dir, DEFAULT_UI_FILES[index]);
        if (target.isFile()) return;
        if (!dir.isDirectory() && !dir.mkdirs()) return;
        try {
            copyAsset(context, DEFAULT_UI_ASSETS[index], target);
        } catch (Throwable ignored) {
        }
    }

    private static void cacheDefaultJson(Context context) {
        for (int i = 0; i < TAB_COUNT; i++) {
            if (defaultJson[i] != null) continue;
            try {
                defaultJson[i] = readAsset(context, DEFAULT_ASSETS[i]);
            } catch (Throwable ignored) {
            }
        }
    }

    private static String readAsset(Context context, String path) throws Exception {
        try (InputStream input = context.getAssets().open(path)) {
            ByteArrayOutputStream output = new ByteArrayOutputStream();
            byte[] buffer = new byte[4096];
            int read;
            while ((read = input.read(buffer)) > 0) output.write(buffer, 0, read);
            return output.toString("UTF-8");
        }
    }

    private static void copyAsset(Context context, String path, File target) throws Exception {
        try (InputStream input = context.getAssets().open(path);
             FileOutputStream output = new FileOutputStream(target)) {
            byte[] buffer = new byte[8192];
            int read;
            while ((read = input.read(buffer)) > 0) output.write(buffer, 0, read);
        }
    }

    private static String read(File file) throws Exception {
        try (FileInputStream input = new FileInputStream(file)) {
            byte[] buffer = new byte[(int) Math.min(64 * 1024, Math.max(1, file.length()))];
            int read = input.read(buffer);
            return new String(buffer, 0, Math.max(0, read), StandardCharsets.UTF_8);
        }
    }
}
