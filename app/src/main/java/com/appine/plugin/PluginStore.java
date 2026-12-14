package com.appine.plugin;

import android.content.Context;
import android.net.Uri;
import android.system.Os;
import android.system.OsConstants;

import com.appine.ubuntu.UbuntuShell;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.File;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/** Appine-native plugin storage: /app/plugins and /app/bin. */
public final class PluginStore {
    public static final String GUEST_ROOT = "/app/plugins";
    public static final String GUEST_BIN = "/app/bin";
    public static final String GUEST_WORKSPACE = "/app/workspace";
    private static final String BASE_PATH =
            "/app/bin:/root/.local/bin:/usr/local/sbin:/usr/local/bin:/usr/sbin:/usr/bin:/sbin:/bin:/system/bin";

    public interface Progress extends PluginPackageArchive.Progress {
    }

    public interface Log {
        void onLine(String line);
    }

    public interface Cancel extends PluginPackageArchive.Cancel {
    }

    private final Context context;
    private final File root;
    private final File stagingRoot;
    private final File bin;

    public PluginStore(Context context) {
        this.context = context.getApplicationContext();
        this.root = new File(this.context.getFilesDir(), "plugins");
        this.stagingRoot = new File(root, ".staging");
        this.bin = new File(this.context.getFilesDir(), "bin");
    }

    public File root() { return root; }

    public List<InstalledPlugin> list() {
        List<InstalledPlugin> result = new ArrayList<>();
        File[] dirs = root.listFiles();
        if (dirs == null) return result;
        for (File dir : dirs) {
            if (!dir.isDirectory() || dir.getName().startsWith(".")) continue;
            try {
                InstalledPlugin plugin = read(dir);
                if (plugin != null) result.add(plugin);
            } catch (Throwable ignored) {
            }
        }
        return result;
    }

    public InstalledPlugin find(String id) {
        for (InstalledPlugin plugin : list()) {
            if (plugin.manifest.id.equals(id)) return plugin;
        }
        return null;
    }

    public PluginManifest inspect(Uri uri) throws Exception {
        try (InputStream input = context.getContentResolver().openInputStream(uri)) {
            if (input == null) throw new IllegalStateException("无法读取插件包");
            return PluginPackageArchive.inspect(input);
        }
    }

    public PluginManifest install(Uri uri, PluginManifest expected, Progress progress, Log log,
                                  Cancel cancel) throws Exception {
        if (uri == null || expected == null) throw new IllegalArgumentException("缺少插件包");
        if (!stagingRoot.exists() && !stagingRoot.mkdirs()) {
            throw new IllegalStateException("无法创建插件临时目录");
        }
        File staging = new File(stagingRoot, "import-" + UUID.randomUUID());
        try {
            try (InputStream input = context.getContentResolver().openInputStream(uri)) {
                if (input == null) throw new IllegalStateException("无法读取插件包");
                PluginManifest actual = PluginPackageArchive.extract(input, staging, progress, cancel);
                if (!actual.id.equals(expected.id) || !actual.version.equals(expected.version)) {
                    throw new IllegalArgumentException("插件清单已变化，请重新导入");
                }
            }
            File pluginRoot = new File(root, expected.id);
            File versionDir = new File(new File(pluginRoot, "versions"), expected.version);
            if (versionDir.exists()) {
                InstalledPlugin existing = find(expected.id);
                if (existing != null && existing.installed
                        && versionDir.getCanonicalFile().equals(existing.versionDir.getCanonicalFile())) {
                    throw new IllegalStateException("该版本已安装，请递增版本号后再导入");
                }
                // A previous failed attempt left this version dir behind: retry is allowed.
                cleanupCommandLinks(expected);
                deleteTree(versionDir);
            }
            File versions = versionDir.getParentFile();
            if (versions != null && !versions.exists() && !versions.mkdirs()) {
                throw new IllegalStateException("无法创建版本目录");
            }
            if (!staging.renameTo(versionDir)) throw new IllegalStateException("无法提交插件版本目录");
            File dataDir = new File(pluginRoot, "data");
            dataDir.mkdirs();
            File logFile = new File(versionDir, "install.log");
            StringBuilder logs = new StringBuilder();
            appendLog(logFile, logs, "# Appine plugin install " + expected.id + " " + expected.version);
            try {
                Map<String, String> env = buildEnvironment(expected, versionDir, dataDir);
                String workDir = guestVersionDir(expected.id, expected.version);
                int index = 1;
                for (String step : expected.installSteps) {
                    appendLog(logFile, logs, "$ [" + index++ + "] " + step);
                    UbuntuShell.Result result = UbuntuShell.exec(context, step, 21600, true,
                            line -> {
                                if (!line.trim().isEmpty()) {
                                    appendLog(logFile, logs, line);
                                    if (log != null) log.onLine(line);
                                }
                            }, env);
                    if (log != null) log.onLine("exit " + result.exitCode);
                    if (result.exitCode != 0) {
                        throw new IllegalStateException(lastLine(result.output, "安装步骤失败"));
                    }
                }
                if (!expected.verifyCommand.isEmpty()) {
                    appendLog(logFile, logs, "$ verify: " + expected.verifyCommand);
                    UbuntuShell.Result verify = UbuntuShell.exec(context, expected.verifyCommand, 60, true,
                            line -> {
                                if (!line.trim().isEmpty()) {
                                    appendLog(logFile, logs, line);
                                    if (log != null) log.onLine(line);
                                }
                            }, env);
                    if (verify.exitCode != 0) {
                        throw new IllegalStateException(lastLine(verify.output, "插件验证失败"));
                    }
                }
                createCommandLinks(expected, expected.version, versionDir);
                writeState(expected, true, null);
                pruneOldVersions(pluginRoot, expected.version);
                cleanupInstallPayload(versionDir);
                return expected;
            } catch (Throwable failure) {
                cleanupCommandLinks(expected);
                writeState(expected, false, failure.getMessage());
                throw failure;
            }
        } finally {
            if (staging.exists()) deleteTree(staging);
        }
    }

    public void uninstall(InstalledPlugin plugin, boolean deleteData, Log log) throws Exception {
        if (plugin == null) return;
        PluginManifest manifest = plugin.manifest;
        Map<String, String> env = buildEnvironment(manifest, plugin.versionDir, plugin.dataDir);
        String scriptError = null;
        for (String step : manifest.uninstallSteps) {
            UbuntuShell.Result result = UbuntuShell.exec(context, step, 300, true,
                    line -> { if (log != null && !line.trim().isEmpty()) log.onLine(line); }, env);
            if (result.exitCode != 0 && scriptError == null) {
                scriptError = lastLine(result.output, "卸载脚本返回非零");
            }
        }
        // Never strand a half-removed plugin: finish the host-side cleanup even when the
        // guest script could not delete every file (for example a foreign-owned symlink).
        if (scriptError != null && log != null) log.onLine("警告：" + scriptError);
        removeCommandLinks(manifest);
        File pluginRoot = new File(root, manifest.id);
        File versions = new File(pluginRoot, "versions");
        if (versions.exists()) deleteTree(versions);
        if (deleteData && plugin.dataDir.exists()) deleteTree(plugin.dataDir);
        File state = new File(pluginRoot, "state.json");
        if (state.exists()) state.delete();
        if (!deleteData || !plugin.dataDir.exists()) {
            // keep data
        }
        if (pluginRoot.exists() && pluginRoot.listFiles() != null && pluginRoot.listFiles().length == 0) {
            pluginRoot.delete();
        }
    }

    public String readLog(InstalledPlugin plugin) {
        if (plugin == null || !plugin.logFile.isFile()) return "";
        try {
            byte[] bytes = new byte[(int) Math.min(256 * 1024L, plugin.logFile.length())];
            try (InputStream input = new java.io.FileInputStream(plugin.logFile)) {
                int read = input.read(bytes);
                return new String(bytes, 0, Math.max(0, read), StandardCharsets.UTF_8);
            }
        } catch (Throwable ignored) {
            return "";
        }
    }

    public static Map<String, String> buildEnvironment(PluginManifest manifest, File versionDir, File dataDir) {
        Map<String, String> env = new LinkedHashMap<>();
        String id = manifest.id;
        String version = manifest.version;
        String versionGuest = guestVersionDir(id, version);
        String tools = versionGuest + "/tools";
        String payload = versionGuest + "/payload";
        String data = guestDataDir(id);
        env.put("APPINE_PLUGIN_ID", id);
        env.put("APPINE_PLUGIN_DIR", versionGuest);
        env.put("APPINE_PLUGIN_TOOLS", tools);
        env.put("APPINE_PLUGIN_PAYLOAD", payload);
        env.put("APPINE_PLUGIN_DATA", data);
        env.put("APPINE_BIN", GUEST_BIN);
        env.put("APPINE_WORKSPACE", GUEST_WORKSPACE);
        for (Map.Entry<String, String> entry : manifest.environment.entrySet()) {
            if ("PATH".equals(entry.getKey())) continue;
            env.put(entry.getKey(), expand(entry.getValue(), id, version, tools, payload, data, GUEST_BIN, GUEST_WORKSPACE));
        }
        List<String> paths = new ArrayList<>();
        for (String entry : manifest.pathEntries) {
            paths.add(expand(entry, id, version, tools, payload, data, GUEST_BIN, GUEST_WORKSPACE));
        }
        paths.add(BASE_PATH);
        StringBuilder path = new StringBuilder();
        for (String entry : paths) {
            if (entry == null || entry.isEmpty()) continue;
            if (path.length() > 0) path.append(':');
            path.append(entry);
        }
        env.put("PATH", path.toString());
        return env;
    }

    public static Map<String, String> activeEnvironment(PluginManifest manifest, String version) {
        String tools = guestVersionDir(manifest.id, version) + "/tools";
        String payload = guestVersionDir(manifest.id, version) + "/payload";
        String data = guestDataDir(manifest.id);
        Map<String, String> env = new LinkedHashMap<>();
        for (Map.Entry<String, String> entry : manifest.environment.entrySet()) {
            if ("PATH".equals(entry.getKey())) continue;
            env.put(entry.getKey(), expand(entry.getValue(), manifest.id, version, tools, payload, data, GUEST_BIN, GUEST_WORKSPACE));
        }
        List<String> paths = new ArrayList<>();
        for (String entry : manifest.pathEntries) {
            paths.add(expand(entry, manifest.id, version, tools, payload, data, GUEST_BIN, GUEST_WORKSPACE));
        }
        paths.add(BASE_PATH);
        StringBuilder path = new StringBuilder();
        for (String entry : paths) {
            if (entry == null || entry.isEmpty()) continue;
            if (path.length() > 0) path.append(':');
            path.append(entry);
        }
        env.put("PATH", path.toString());
        return env;
    }

    public static String guestVersionDir(String id, String version) {
        return GUEST_ROOT + "/" + id + "/versions/" + version;
    }

    public static String guestDataDir(String id) {
        return GUEST_ROOT + "/" + id + "/data";
    }

    public static String expand(String value, String id, String version, String tools,
                                String payload, String data, String bin, String workspace) {
        if (value == null) return "";
        return value.replace("{id}", id)
                .replace("{version}", version)
                .replace("{tools}", tools)
                .replace("{payload}", payload)
                .replace("{data}", data)
                .replace("{bin}", bin)
                .replace("{workspace}", workspace);
    }

    private void createCommandLinks(PluginManifest manifest, String version, File versionDir) throws Exception {
        if (!bin.exists() && !bin.mkdirs()) throw new IllegalStateException("无法创建 /app/bin");
        List<String> old = stateCommands(manifest.id);
        String guestVersion = guestVersionDir(manifest.id, version);
        for (String command : manifest.commandLinks) {
            File target = new File(new File(versionDir, "tools/bin"), command);
            if (!target.exists() && !isSymlink(target)) {
                throw new IllegalStateException("命令入口不存在：tools/bin/" + command);
            }
            File wrapper = new File(bin, command);
            if (isSymlink(wrapper)) {
                String link = Os.readlink(wrapper.getAbsolutePath());
                if (!link.startsWith(guestVersion + "/")) {
                    throw new IllegalStateException("/app/bin/" + command + " 已被其他程序占用");
                }
                wrapper.delete();
            } else if (wrapper.exists()) {
                if (!isOurWrapper(wrapper, manifest.id)) {
                    throw new IllegalStateException("/app/bin/" + command + " 已被其他程序占用");
                }
                wrapper.delete();
            }
            String guestTarget = guestVersion + "/tools/bin/" + command;
            String content = "#!/bin/sh\nexec \"" + guestTarget + "\" \"$@\"\n"
                    + "# appine-plugin:" + manifest.id + "\n";
            try (FileOutputStream output = new FileOutputStream(wrapper)) {
                output.write(content.getBytes(StandardCharsets.UTF_8));
            }
            wrapper.setExecutable(true, false);
            wrapper.setReadable(true, false);
        }
        for (String command : old) {
            if (!manifest.commandLinks.contains(command)) removeWrapper(command, manifest.id);
        }
    }

    private void removeCommandLinks(PluginManifest manifest) {
        for (String command : manifest.commandLinks) removeWrapper(command, manifest.id);
    }

    private void cleanupCommandLinks(PluginManifest manifest) {
        String guestVersion = guestVersionDir(manifest.id, manifest.version);
        for (String command : manifest.commandLinks) {
            File wrapper = new File(bin, command);
            if (isSymlink(wrapper)) {
                try {
                    if (Os.readlink(wrapper.getAbsolutePath()).startsWith(guestVersion + "/")) {
                        wrapper.delete();
                    }
                } catch (Throwable ignored) {
                }
            } else if (isOurWrapper(wrapper, manifest.id)) {
                wrapper.delete();
            }
        }
    }

    private void removeWrapper(String command, String id) {
        File wrapper = new File(bin, command);
        if (isSymlink(wrapper) && isOurWrapper(wrapper, id)) {
            wrapper.delete();
            return;
        }
        if (wrapper.isFile() && isOurWrapper(wrapper, id)) wrapper.delete();
    }

    private static boolean isSymlink(File file) {
        try {
            android.system.StructStat stat = Os.lstat(file.getAbsolutePath());
            return OsConstants.S_ISLNK(stat.st_mode);
        } catch (Throwable ignored) {
            return false;
        }
    }

    private boolean isOurWrapper(File file, String id) {
        try {
            if (isSymlink(file)) {
                return Os.readlink(file.getAbsolutePath()).contains("/tools/bin/");
            }
            if (file.length() > 4096) return false;
            byte[] bytes = new byte[(int) file.length()];
            try (InputStream input = new java.io.FileInputStream(file)) {
                int read = input.read(bytes);
                return new String(bytes, 0, Math.max(0, read), StandardCharsets.UTF_8)
                        .contains("# appine-plugin:" + id);
            }
        } catch (Throwable ignored) {
            return false;
        }
    }

    private List<String> stateCommands(String id) {
        File state = new File(new File(root, id), "state.json");
        List<String> commands = new ArrayList<>();
        try {
            if (!state.isFile()) return commands;
            byte[] bytes = new byte[(int) Math.min(1024 * 1024L, state.length())];
            try (InputStream input = new java.io.FileInputStream(state)) {
                int read = input.read(bytes);
                JSONObject object = new JSONObject(new String(bytes, 0, Math.max(0, read), StandardCharsets.UTF_8));
                JSONArray array = object.optJSONArray("commands");
                if (array != null) for (int i = 0; i < array.length(); i++) commands.add(array.optString(i));
            }
        } catch (Throwable ignored) {
        }
        return commands;
    }

    private void writeState(PluginManifest manifest, boolean installed, String error) {
        File pluginRoot = new File(root, manifest.id);
        pluginRoot.mkdirs();
        JSONObject object = new JSONObject();
        try {
            object.put("id", manifest.id);
            object.put("name", manifest.name);
            object.put("version", manifest.version);
            object.put("installed", installed);
            object.put("error", error == null ? "" : error);
            object.put("launchType", manifest.launchType);
            object.put("launchCommand", manifest.launchCommand);
            object.put("installedAt", System.currentTimeMillis());
            JSONArray commands = new JSONArray();
            for (String command : manifest.commandLinks) commands.put(command);
            object.put("commands", commands);
            try (FileOutputStream output = new FileOutputStream(new File(pluginRoot, "state.json"))) {
                output.write(object.toString().getBytes(StandardCharsets.UTF_8));
            }
        } catch (Throwable ignored) {
        }
    }

    private InstalledPlugin read(File pluginRoot) throws Exception {
        File stateFile = new File(pluginRoot, "state.json");
        if (!stateFile.isFile()) return null;
        String text;
        try (InputStream input = new java.io.FileInputStream(stateFile)) {
            byte[] bytes = new byte[(int) Math.min(1024 * 1024L, stateFile.length())];
            int read = input.read(bytes);
            text = new String(bytes, 0, Math.max(0, read), StandardCharsets.UTF_8);
        }
        JSONObject state = new JSONObject(text);
        String id = state.optString("id");
        String version = state.optString("version");
        File versionDir = new File(pluginRoot, "versions/" + version);
        File manifestFile = new File(versionDir, "manifest.json");
        if (!manifestFile.isFile()) return null;
        String manifestText;
        try (InputStream input = new java.io.FileInputStream(manifestFile)) {
            byte[] bytes = new byte[(int) Math.min(1024 * 1024L, manifestFile.length())];
            int read = input.read(bytes);
            manifestText = new String(bytes, 0, Math.max(0, read), StandardCharsets.UTF_8);
        }
        PluginManifest manifest = PluginManifest.parse(manifestText);
        if (!manifest.id.equals(id) || !manifest.version.equals(version)) return null;
        return new InstalledPlugin(manifest, state.optBoolean("installed", false),
                state.optString("error", ""), state.optLong("installedAt", 0L),
                versionDir, new File(pluginRoot, "data"), stateFile,
                new File(versionDir, "install.log"));
    }

    private void appendLog(File file, StringBuilder memory, String line) {
        if (line == null) return;
        if (memory != null) {
            memory.append(line).append('\n');
            if (memory.length() > 512 * 1024) memory.delete(0, memory.length() - 512 * 1024);
        }
        try (FileOutputStream output = new FileOutputStream(file, true)) {
            output.write((line + "\n").getBytes(StandardCharsets.UTF_8));
        } catch (Throwable ignored) {
        }
    }

    private static String lastLine(String text, String fallback) {
        if (text == null) return fallback;
        String[] lines = text.split("\n");
        for (int i = lines.length - 1; i >= 0; i--) {
            String value = lines[i].trim();
            if (!value.isEmpty()) return value;
        }
        return fallback;
    }

    private static void deleteTree(File file) {
        if (file == null) return;
        // Do not follow symlinks: dangling symlinks return exists()==false in Java.
        boolean symlink = isSymlink(file);
        if (!symlink && !file.exists()) return;
        if (!symlink && file.isDirectory()) {
            File[] children = file.listFiles();
            if (children != null) for (File child : children) deleteTree(child);
        }
        file.delete();
    }

    /** Removes offline payload archives/files after install while keeping scripts/ for uninstall. */
    private static void cleanupInstallPayload(File versionDir) {
        File payload = new File(versionDir, "payload");
        if (isSymlink(payload) || !payload.isDirectory()) return;
        File[] children = payload.listFiles();
        if (children == null) return;
        for (File child : children) {
            if ("scripts".equals(child.getName())) continue;
            deleteTree(child);
        }
    }

    /** After a successful install only the active version is kept. */
    private static void pruneOldVersions(File pluginRoot, String keepVersion) {
        File versions = new File(pluginRoot, "versions");
        File[] dirs = versions.listFiles();
        if (dirs == null) return;
        for (File dir : dirs) {
            if (!dir.isDirectory() || dir.getName().equals(keepVersion)) continue;
            deleteTree(dir);
        }
    }

    /** Housekeeping for left-over version dirs from failed or superseded installs. */
    public void pruneInactiveVersions() {
        for (InstalledPlugin plugin : list()) {
            pruneOldVersions(new File(root, plugin.manifest.id), plugin.manifest.version);
        }
    }
}
