package com.appine.plugin;

import android.content.Context;

import com.appine.core.PRootConfig;
import com.appine.environment.EnvironmentVariableStore;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** Injects active plugin environment and PATH entries into every PRoot launch. */
public final class PluginEnvironmentResolver {
    private PluginEnvironmentResolver() {
    }

    public static Map<String, String> values(Context context) {
        Map<String, String> merged = new LinkedHashMap<>();
        StringBuilder paths = new StringBuilder();
        PluginStore store = new PluginStore(context);
        for (InstalledPlugin plugin : store.list()) {
            if (!plugin.installed) continue;
            try {
                Map<String, String> values = PluginStore.activeEnvironment(
                        plugin.manifest, plugin.manifest.version);
                String path = values.remove("PATH");
                merged.putAll(values);
                if (path != null && !path.isEmpty()) {
                    String[] entries = path.split(":");
                    for (String entry : entries) {
                        if (entry.isEmpty()) continue;
                        if (paths.indexOf(entry) >= 0) continue;
                        if (paths.length() > 0) paths.append(':');
                        paths.append(entry);
                    }
                }
            } catch (Throwable ignored) {
            }
        }
        if (paths.length() > 0) {
            String existing = merged.get("PATH");
            if (existing == null || existing.isEmpty()) {
                merged.put("PATH", paths.toString());
            } else {
                merged.put("PATH", paths + ":" + existing);
            }
        }
        return merged;
    }

    public static void apply(Context context, PRootConfig.Builder builder) {
        Map<String, String> plugin = values(context);
        String pluginPath = plugin.remove("PATH");
        Map<String, String> user = EnvironmentVariableStore.get(context).values();
        builder.addEnvs(plugin);
        builder.addEnvs(user);
        if (pluginPath != null && !pluginPath.isEmpty()) {
            String userPath = user.get("PATH");
            builder.addEnv("PATH", userPath == null || userPath.isEmpty()
                    ? pluginPath : pluginPath + ":" + userPath);
        }
    }
}
