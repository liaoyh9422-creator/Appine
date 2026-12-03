package com.appine.plugin;

import org.json.JSONArray;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Pattern;

/** Appine-native plugin manifest. */
public final class PluginManifest {
    private static final Pattern ID = Pattern.compile("[a-z0-9][a-z0-9-]{1,63}");
    private static final Pattern VERSION = Pattern.compile("[A-Za-z0-9][A-Za-z0-9._+-]{0,127}");
    private static final Pattern COMMAND = Pattern.compile("[A-Za-z0-9][A-Za-z0-9._+-]{0,63}");

    public final int schemaVersion;
    public final String id;
    public final String name;
    public final String description;
    public final String version;
    public final List<String> architectures;
    public final String launchType;
    public final List<String> installSteps;
    public final List<String> uninstallSteps;
    public final String launchCommand;
    public final String verifyCommand;
    public final List<String> commandLinks;
    public final Map<String, String> environment;
    public final List<String> pathEntries;
    public final List<String> permissions;

    private PluginManifest(JSONObject o) throws Exception {
        schemaVersion = o.optInt("schemaVersion", 1);
        id = o.optString("id");
        name = o.optString("name");
        description = o.optString("description");
        version = o.optString("version");
        architectures = strings(o.optJSONArray("architectures"));
        launchType = o.optString("launchType", "command");
        installSteps = strings(o.optJSONArray("installSteps"));
        uninstallSteps = strings(o.optJSONArray("uninstallSteps"));
        launchCommand = o.optString("launchCommand", "");
        verifyCommand = o.optString("verifyCommand", "");
        commandLinks = strings(o.optJSONArray("commandLinks"));
        environment = new LinkedHashMap<>();
        JSONObject env = o.optJSONObject("environment");
        if (env != null) {
            java.util.Iterator<String> keys = env.keys();
            while (keys.hasNext()) {
                String key = keys.next();
                environment.put(key, env.optString(key));
            }
        }
        pathEntries = strings(o.optJSONArray("pathEntries"));
        permissions = strings(o.optJSONArray("permissions"));
    }

    public static PluginManifest parse(String text) throws Exception {
        if (text == null || text.getBytes("UTF-8").length > 1024 * 1024) {
            throw new IllegalArgumentException("manifest.json 过大");
        }
        PluginManifest manifest = new PluginManifest(new JSONObject(text));
        manifest.validate();
        return manifest;
    }

    public void validate() {
        if (schemaVersion != 1) throw new IllegalArgumentException("不支持的插件 Schema");
        if (!ID.matcher(id).matches()) throw new IllegalArgumentException("非法插件 ID");
        if (name.trim().isEmpty() || name.length() > 100) throw new IllegalArgumentException("请输入插件名称");
        if (!VERSION.matcher(version).matches()) throw new IllegalArgumentException("非法插件版本");
        if (architectures.isEmpty() || !containsArchitecture("arm64")) {
            throw new IllegalArgumentException("插件必须支持 ARM64");
        }
        if (!"command".equals(launchType) && !"pty".equals(launchType) && !"one_shot".equals(launchType)) {
            throw new IllegalArgumentException("不支持的启动类型");
        }
        if (commandLinks.size() > 64) throw new IllegalArgumentException("命令入口过多");
        List<String> seen = new ArrayList<>();
        for (String command : commandLinks) {
            if (!COMMAND.matcher(command).matches()) throw new IllegalArgumentException("非法命令入口：" + command);
            if (seen.contains(command)) throw new IllegalArgumentException("命令入口重复：" + command);
            seen.add(command);
        }
        if (installSteps.size() > 128 || uninstallSteps.size() > 128) {
            throw new IllegalArgumentException("安装步骤过多");
        }
        if (pathEntries.size() > 64) throw new IllegalArgumentException("PATH 条目过多");
        if (environment.size() > 64) throw new IllegalArgumentException("环境变量过多");
        for (String key : environment.keySet()) {
            if (!key.matches("[A-Za-z_][A-Za-z0-9_]*")) throw new IllegalArgumentException("非法环境变量名：" + key);
        }
    }


    /** Re-serializes the validated manifest for the install service. */
    public JSONObject toJson() {
        JSONObject object = new JSONObject();
        try {
            object.put("schemaVersion", schemaVersion);
            object.put("id", id);
            object.put("name", name);
            object.put("description", description);
            object.put("version", version);
            JSONArray arch = new JSONArray();
            for (String value : architectures) arch.put(value);
            object.put("architectures", arch);
            object.put("launchType", launchType);
            object.put("launchCommand", launchCommand);
            object.put("verifyCommand", verifyCommand);
            JSONArray install = new JSONArray();
            for (String value : installSteps) install.put(value);
            object.put("installSteps", install);
            JSONArray uninstall = new JSONArray();
            for (String value : uninstallSteps) uninstall.put(value);
            object.put("uninstallSteps", uninstall);
            JSONArray commands = new JSONArray();
            for (String value : commandLinks) commands.put(value);
            object.put("commandLinks", commands);
            JSONObject env = new JSONObject();
            for (Map.Entry<String, String> entry : environment.entrySet()) {
                env.put(entry.getKey(), entry.getValue());
            }
            object.put("environment", env);
            JSONArray paths = new JSONArray();
            for (String value : pathEntries) paths.put(value);
            object.put("pathEntries", paths);
            JSONArray perms = new JSONArray();
            for (String value : permissions) perms.put(value);
            object.put("permissions", perms);
        } catch (Throwable ignored) {
        }
        return object;
    }

    private boolean containsArchitecture(String value) {
        for (String arch : architectures) {
            if (arch.equalsIgnoreCase(value) || arch.equalsIgnoreCase("aarch64")) return true;
        }
        return false;
    }

    private static List<String> strings(JSONArray array) {
        List<String> result = new ArrayList<>();
        if (array == null) return result;
        for (int i = 0; i < array.length(); i++) {
            String value = array.optString(i, "").trim();
            if (!value.isEmpty()) result.add(value);
        }
        return result;
    }
}
