package com.appine.plugin;

import android.content.Context;
import android.util.Log;

import com.appine.rootfs.UbuntuInstaller;

import java.io.File;
import java.io.FileOutputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Publishes each installed plugin's environment to {@code /etc/profile.d}, so login
 * shells (SSH) see the same PATH and variables the app injects into PRoot launches.
 *
 * <p>Files are named {@code 50-appine-<id>.sh} and removed when the plugin is gone.
 */
public final class PluginProfileWriter {
    private static final String TAG = "PluginProfile";
    private static final String PREFIX = "50-appine-";
    private static final String SUFFIX = ".sh";

    private PluginProfileWriter() {
    }

    public static void sync(Context context) {
        try {
            File rootfs = UbuntuInstaller.rootfsDir(context);
            if (!rootfs.isDirectory()) return;
            File dir = new File(rootfs, "etc/profile.d");
            if (!dir.isDirectory() && !dir.mkdirs()) return;

            Map<String, String> desired = new LinkedHashMap<>();
            for (InstalledPlugin plugin : new PluginStore(context).list()) {
                if (!plugin.installed) continue;
                desired.put(plugin.manifest.id, script(plugin.manifest));
            }

            File[] existing = dir.listFiles();
            if (existing != null) {
                for (File file : existing) {
                    String name = file.getName();
                    if (!name.startsWith(PREFIX) || !name.endsWith(SUFFIX)) continue;
                    String id = name.substring(PREFIX.length(), name.length() - SUFFIX.length());
                    if (!desired.containsKey(id)) file.delete();
                }
            }
            for (Map.Entry<String, String> entry : desired.entrySet()) {
                writeText(new File(dir, PREFIX + entry.getKey() + SUFFIX), entry.getValue());
            }
        } catch (Throwable failure) {
            Log.w(TAG, "Unable to sync plugin profiles", failure);
        }
    }

    private static String script(PluginManifest manifest) {
        String tools = PluginStore.guestVersionDir(manifest.id, manifest.version) + "/tools";
        String payload = PluginStore.guestVersionDir(manifest.id, manifest.version) + "/payload";
        String data = PluginStore.guestDataDir(manifest.id);
        StringBuilder script = new StringBuilder();
        script.append("# Managed by Appine. Plugin: ")
                .append(manifest.id).append(' ').append(manifest.version).append('\n');

        List<String> paths = new ArrayList<>();
        for (String entry : manifest.pathEntries) {
            String expanded = PluginStore.expand(entry, manifest.id, manifest.version, tools,
                    payload, data, PluginStore.GUEST_BIN, PluginStore.GUEST_WORKSPACE);
            if (!expanded.isEmpty() && !paths.contains(expanded)) paths.add(expanded);
        }
        if (!paths.isEmpty()) {
            script.append("export PATH=\"");
            for (int i = 0; i < paths.size(); i++) {
                if (i > 0) script.append(':');
                script.append(paths.get(i));
            }
            script.append(":$PATH\"\n");
        }

        for (Map.Entry<String, String> entry : manifest.environment.entrySet()) {
            if ("PATH".equals(entry.getKey())) continue;
            String value = PluginStore.expand(entry.getValue(), manifest.id, manifest.version,
                    tools, payload, data, PluginStore.GUEST_BIN, PluginStore.GUEST_WORKSPACE);
            script.append("export ").append(entry.getKey()).append('=')
                    .append(quote(value)).append('\n');
        }
        return script.toString();
    }

    private static String quote(String value) {
        return "'" + value.replace("'", "'\\''") + "'";
    }

    private static void writeText(File target, String text) {
        try {
            File parent = target.getParentFile();
            if (parent != null && !parent.isDirectory() && !parent.mkdirs()) return;
            File temp = new File(parent, "." + target.getName() + ".tmp");
            try (FileOutputStream output = new FileOutputStream(temp)) {
                output.write(text.getBytes(StandardCharsets.UTF_8));
                output.getFD().sync();
            }
            temp.setReadable(true, false);
            temp.setWritable(true, false);
            if (target.exists() && !target.delete()) return;
            if (!temp.renameTo(target)) return;
            target.setReadable(true, false);
            target.setWritable(true, false);
        } catch (Throwable ignored) {
        }
    }
}
