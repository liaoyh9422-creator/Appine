package com.appine.opencode;

import android.content.Context;
import android.content.SharedPreferences;
import android.security.keystore.KeyGenParameterSpec;
import android.security.keystore.KeyProperties;
import android.util.Base64;
import android.util.Log;

import com.appine.rootfs.UbuntuInstaller;

import org.json.JSONObject;

import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.nio.charset.StandardCharsets;
import java.security.KeyStore;
import java.util.ArrayList;
import java.util.List;

import javax.crypto.Cipher;
import javax.crypto.KeyGenerator;
import javax.crypto.SecretKey;
import javax.crypto.spec.GCMParameterSpec;

/** Persistent settings, provider CRUD and Keystore-backed API keys for OpenCode. */
public final class OpenCodeStore {
    private static final String TAG = "OpenCodeStore";
    private static final String PREFS = "appine_opencode";
    private static final String KEY_ALIAS = "appine-opencode-key";
    private static final String TRANSFORMATION = "AES/GCM/NoPadding";
    private static final int GCM_TAG_LENGTH = 128;
    private static final int GCM_IV_LENGTH = 12;
    private static final String PACKAGE = "@opencode/ai/providers/openai-compatible";

    private static final String K_NAME = "provider_name";
    private static final String K_ID = "provider_id";
    private static final String K_URL = "base_url";
    private static final String K_MODEL = "model_id";
    private static final String K_CONTEXT = "context_limit";
    private static final String K_OUTPUT = "output_limit";
    private static final String K_KEY_PREFIX = "key_";

    private final Context context;
    private final SharedPreferences prefs;

    public OpenCodeStore(Context context) {
        this.context = context.getApplicationContext();
        this.prefs = this.context.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
    }

    public static File configFile(Context context) {
        File dir = new File(UbuntuInstaller.rootfsDir(context), "root/.config/opencode");
        File json = new File(dir, "opencode.json");
        if (json.isFile()) return json;
        File jsonc = new File(dir, "opencode.jsonc");
        return jsonc.isFile() ? jsonc : json;
    }

    public static File secretsDir(Context context) {
        return new File(UbuntuInstaller.rootfsDir(context), "root/.config/opencode/secrets");
    }

    public static File keyFile(Context context, String providerId) {
        return new File(secretsDir(context), providerId + ".key");
    }

    public String providerName() {
        return prefs.getString(K_NAME, "");
    }

    public void setProviderName(String value) {
        prefs.edit().putString(K_NAME, value == null ? "" : value).apply();
    }

    public String providerId() {
        return prefs.getString(K_ID, "");
    }

    public void setProviderId(String value) {
        prefs.edit().putString(K_ID, value == null ? "" : value).apply();
    }

    public String baseUrl() {
        return prefs.getString(K_URL, "");
    }

    public void setBaseUrl(String value) {
        prefs.edit().putString(K_URL, value == null ? "" : value).apply();
    }

    public String modelId() {
        return prefs.getString(K_MODEL, "");
    }

    public void setModelId(String value) {
        prefs.edit().putString(K_MODEL, value == null ? "" : value).apply();
    }

    public int contextLimit() {
        return prefs.getInt(K_CONTEXT, 128000);
    }

    public void setContextLimit(int value) {
        prefs.edit().putInt(K_CONTEXT, value).apply();
    }

    public int outputLimit() {
        return prefs.getInt(K_OUTPUT, 8192);
    }

    public void setOutputLimit(int value) {
        prefs.edit().putInt(K_OUTPUT, value).apply();
    }

    public String apiKey(String providerId) {
        String stored = prefs.getString(K_KEY_PREFIX + providerId, "");
        if (stored == null || stored.isEmpty()) return "";
        String value = decrypt(stored);
        return value == null ? "" : value;
    }

    public void setApiKey(String providerId, String key) {
        if (key == null || key.isEmpty()) {
            prefs.edit().remove(K_KEY_PREFIX + providerId).apply();
            return;
        }
        String encrypted = encrypt(key);
        if (encrypted != null) {
            prefs.edit().putString(K_KEY_PREFIX + providerId, encrypted).apply();
        }
    }

    public boolean keyExists(String providerId) {
        File file = keyFile(context, providerId);
        if (file.isFile() && file.length() > 0) return true;
        String stored = prefs.getString(K_KEY_PREFIX + providerId, "");
        if (stored != null && !stored.isEmpty()) return true;
        JSONObject config = readConfig();
        JSONObject providers = config.optJSONObject("providers");
        JSONObject provider = providers == null ? null : providers.optJSONObject(providerId);
        JSONObject settings = provider == null ? null : provider.optJSONObject("settings");
        return settings != null && !settings.optString("apiKey", "").trim().isEmpty();
    }

    public String readKey(String providerId) {
        JSONObject config = readConfig();
        JSONObject providers = config.optJSONObject("providers");
        JSONObject provider = providers == null ? null : providers.optJSONObject(providerId);
        JSONObject settings = provider == null ? null : provider.optJSONObject("settings");
        String literal = settings == null ? "" : settings.optString("apiKey", "").trim();
        if (!literal.isEmpty() && !literal.startsWith("{file:")) return literal;
        File file = keyFile(context, providerId);
        if (file.isFile()) {
            try {
                long length = Math.min(file.length(), 16384L);
                byte[] bytes = new byte[(int) Math.max(1, length)];
                int read;
                try (FileInputStream input = new FileInputStream(file)) {
                    read = input.read(bytes);
                }
                String value = new String(bytes, 0, Math.max(0, read), StandardCharsets.UTF_8).trim();
                if (!value.isEmpty()) return value;
            } catch (Throwable failure) {
                Log.w(TAG, "Cannot read key file", failure);
            }
        }
        return apiKey(providerId);
    }

    public void writeKey(String providerId, String key) throws Exception {
        File dir = secretsDir(context);
        if (!dir.isDirectory() && !dir.mkdirs()) {
            throw new IllegalStateException("无法创建 secrets 目录");
        }
        dir.setReadable(true, true);
        dir.setWritable(true, true);
        dir.setExecutable(true, true);
        File file = keyFile(context, providerId);
        try (FileOutputStream output = new FileOutputStream(file)) {
            output.write(key.getBytes(StandardCharsets.UTF_8));
            output.getFD().sync();
        }
        file.setReadable(true, true);
        file.setWritable(true, true);
        file.setExecutable(false, false);
        setApiKey(providerId, key);
    }

    /** First customN not present in the current OpenCode config. */
    public synchronized int nextIndex() {
        JSONObject config = readConfig();
        JSONObject providers = config.optJSONObject("providers");
        JSONObject legacy = config.optJSONObject("provider");
        for (int i = 1; i < 1000; i++) {
            String key = "custom" + i;
            boolean used = (providers != null && providers.has(key))
                    || (legacy != null && legacy.has(key));
            if (!used) return i;
        }
        return 1;
    }

    public synchronized List<OpenCodeProfile> listProfiles() {
        List<OpenCodeProfile> result = new ArrayList<>();
        JSONObject config = readConfig();
        JSONObject providers = config.optJSONObject("providers");
        if (providers == null) return result;
        String activeProvider = activeProvider(config);
        String activeModel = activeModel(config);
        java.util.Iterator<String> keys = providers.keys();
        while (keys.hasNext()) {
            String id = keys.next();
            JSONObject provider = providers.optJSONObject(id);
            if (provider == null) continue;
            OpenCodeProfile profile = new OpenCodeProfile(id);
            profile.name = provider.optString("name", id);
            JSONObject settings = provider.optJSONObject("settings");
            if (settings != null) {
                profile.baseUrl = settings.optString("baseURL", "");
            }
            JSONObject models = provider.optJSONObject("models");
            if (models != null) {
                java.util.Iterator<String> modelKeys = models.keys();
                while (modelKeys.hasNext()) {
                    String model = modelKeys.next();
                    JSONObject entry = models.optJSONObject(model);
                    boolean disabled = entry != null && entry.optBoolean("disabled", false);
                    profile.models.add(model);
                    profile.modelEnabled.put(model, !disabled);
                    if (profile.models.size() == 1 && entry != null) {
                        JSONObject limit = entry.optJSONObject("limit");
                        if (limit != null) {
                            profile.contextLimit = limit.optInt("context", 128000);
                            profile.outputLimit = limit.optInt("output", 8192);
                        }
                        JSONObject modelSettings = entry.optJSONObject("settings");
                        if (modelSettings != null) {
                            String effort = modelSettings.optString("reasoningEffort", "high").trim();
                            if (!effort.isEmpty()) profile.reasoningEffort = effort;
                        }
                    }
                }
            }
            profile.enabled = false;
            for (Boolean value : profile.modelEnabled.values()) {
                if (value != null && value) {
                    profile.enabled = true;
                    break;
                }
            }
            profile.active = id.equals(activeProvider) && profile.enabled;
            if (profile.active && activeModel != null && profile.models.contains(activeModel)) {
                profile.activeModel = activeModel;
            } else if (!profile.models.isEmpty()) {
                profile.activeModel = profile.models.get(0);
            }
            profile.keyPresent = keyExists(id);
            result.add(profile);
        }
        return result;
    }

    public synchronized void saveProfile(OpenCodeProfile profile, String newKey,
                                         boolean replaceKey) throws Exception {
        if (profile == null || profile.id == null || profile.id.isEmpty()) {
            throw new IllegalArgumentException("缺少 Provider ID");
        }
        JSONObject config = readConfig();
        JSONObject providers = config.optJSONObject("providers");
        if (providers == null) {
            providers = new JSONObject();
            config.put("providers", providers);
        }
        JSONObject provider = providers.optJSONObject(profile.id);
        if (provider == null) provider = new JSONObject();
        provider.put("name", profile.name == null ? profile.id : profile.name);
        if (!provider.has("package")) provider.put("package", PACKAGE);
        JSONObject settings = provider.optJSONObject("settings");
        if (settings == null) settings = new JSONObject();
        settings.put("baseURL", profile.baseUrl == null ? "" : profile.baseUrl);
        String keyValue = newKey == null ? "" : newKey.trim();
        if (keyValue.isEmpty()) keyValue = readKey(profile.id);
        if (keyValue.isEmpty()) throw new IllegalStateException("缺少 API Key");
        settings.put("apiKey", keyValue);
        provider.put("settings", settings);

        JSONObject oldModels = provider.optJSONObject("models");
        JSONObject models = new JSONObject();
        for (String model : profile.models) {
            if (model == null || model.trim().isEmpty()) continue;
            String id = model.trim();
            JSONObject entry = oldModels == null ? null : oldModels.optJSONObject(id);
            if (entry == null) entry = new JSONObject();
            entry.put("modelID", id);
            if (!entry.has("name")) entry.put("name", id);
            JSONObject limit = entry.optJSONObject("limit");
            if (limit == null) limit = new JSONObject();
            limit.put("context", Math.max(1, profile.contextLimit));
            limit.put("output", Math.max(1, profile.outputLimit));
            entry.put("limit", limit);
            JSONObject modelSettings = entry.optJSONObject("settings");
            if (modelSettings == null) modelSettings = new JSONObject();
            String effort = profile.reasoningEffort == null ? "" : profile.reasoningEffort.trim();
            if (effort.isEmpty()) effort = "high";
            modelSettings.put("reasoningEffort", effort);
            entry.put("settings", modelSettings);
            Boolean enabled = profile.modelEnabled.get(id);
            if (enabled != null && !enabled) entry.put("disabled", true);
            else entry.remove("disabled");
            models.put(id, entry);
        }
        provider.put("models", models);
        providers.put(profile.id, provider);
        config.put("providers", providers);
        if (profile.active && !profile.models.isEmpty()) {
            String model = profile.activeModel == null ? "" : profile.activeModel.trim();
            if (model.isEmpty() || !profile.models.contains(model)) model = profile.models.get(0);
            JSONObject activeEntry = models.optJSONObject(model);
            if (activeEntry != null) {
                activeEntry.remove("disabled");
                models.put(model, activeEntry);
            }
            config.put("model", profile.id + "/" + model);
        }
        writeConfig(config);
        try {
            writeKey(profile.id, keyValue);
        } catch (Throwable ignored) {
            // The config itself carries the key; the file is only a convenience copy.
        }
        JSONObject check = readConfig();
        JSONObject checkProviders = check.optJSONObject("providers");
        JSONObject checkProvider = checkProviders == null
                ? null : checkProviders.optJSONObject(profile.id);
        JSONObject checkModels = checkProvider == null
                ? null : checkProvider.optJSONObject("models");
        if (checkProvider == null || checkModels == null || checkModels.length() == 0) {
            throw new IllegalStateException("配置写入后校验失败");
        }
        JSONObject checkSettings = checkProvider.optJSONObject("settings");
        if (checkSettings == null || checkSettings.optString("apiKey", "").trim().isEmpty()) {
            throw new IllegalStateException("配置缺少 API Key");
        }
    }

    public synchronized void setEnabled(String id, boolean enabled) throws Exception {
        JSONObject config = readConfig();
        JSONObject providers = config.optJSONObject("providers");
        if (providers == null) throw new IllegalStateException("配置不存在");
        JSONObject provider = providers.optJSONObject(id);
        if (provider == null) throw new IllegalStateException("配置不存在");
        JSONObject models = provider.optJSONObject("models");
        if (models != null) {
            java.util.Iterator<String> keys = models.keys();
            while (keys.hasNext()) {
                JSONObject entry = models.optJSONObject(keys.next());
                if (entry == null) continue;
                if (enabled) entry.remove("disabled");
                else entry.put("disabled", true);
            }
        }
        boolean wasActive = id.equals(activeProvider(config));
        if (!enabled && wasActive) config.remove("model");
        writeConfig(config);
        if (!enabled && wasActive) activateFirstEnabled(id);
    }

    public synchronized void setActive(String id, String model) throws Exception {
        JSONObject config = readConfig();
        JSONObject providers = config.optJSONObject("providers");
        JSONObject provider = providers == null ? null : providers.optJSONObject(id);
        if (provider == null) throw new IllegalStateException("配置不存在");
        JSONObject models = provider.optJSONObject("models");
        if (models == null || !models.has(model)) throw new IllegalStateException("模型不存在");
        JSONObject entry = models.optJSONObject(model);
        if (entry == null) entry = new JSONObject();
        entry.remove("disabled");
        models.put(model, entry);
        provider.put("models", models);
        providers.put(id, provider);
        config.put("providers", providers);
        config.put("model", id + "/" + model);
        writeConfig(config);
    }

    public synchronized void deleteProfile(String id) throws Exception {
        JSONObject config = readConfig();
        JSONObject providers = config.optJSONObject("providers");
        if (providers == null || !providers.has(id)) throw new IllegalStateException("配置不存在");
        boolean wasActive = id.equals(activeProvider(config));
        providers.remove(id);
        config.put("providers", providers);
        if (wasActive) config.remove("model");
        writeConfig(config);
        File key = keyFile(context, id);
        if (key.isFile()) key.delete();
        setApiKey(id, "");
        if (wasActive) activateFirstEnabled(id);
    }

    private void activateFirstEnabled(String exclude) throws Exception {
        List<OpenCodeProfile> profiles = listProfiles();
        for (OpenCodeProfile profile : profiles) {
            if (profile.id.equals(exclude) || !profile.enabled || profile.models.isEmpty()) continue;
            String model = profile.activeModel == null ? "" : profile.activeModel.trim();
            if (model.isEmpty() || !profile.models.contains(model)) model = profile.models.get(0);
            setActive(profile.id, model);
            return;
        }
    }

    public synchronized JSONObject readConfig() {
        File file = configFile(context);
        if (!file.isFile()) return new JSONObject();
        try {
            long length = Math.min(file.length(), 2L * 1024 * 1024);
            byte[] bytes = new byte[(int) Math.max(1, length)];
            int read;
            try (FileInputStream input = new FileInputStream(file)) {
                read = input.read(bytes);
            }
            String text = new String(bytes, 0, Math.max(0, read), StandardCharsets.UTF_8).trim();
            if (text.isEmpty()) return new JSONObject();
            return new JSONObject(text);
        } catch (Throwable failure) {
            Log.w(TAG, "Cannot read OpenCode config", failure);
            return new JSONObject();
        }
    }

    public synchronized void writeConfig(JSONObject config) throws Exception {
        File file = configFile(context);
        File parent = file.getParentFile();
        if (parent != null && !parent.isDirectory() && !parent.mkdirs()) {
            throw new IllegalStateException("无法创建 OpenCode 配置目录");
        }
        if (file.isFile()) {
            File backup = new File(parent, file.getName() + ".bak." + System.currentTimeMillis());
            copy(file, backup);
        }
        File temp = new File(parent, "." + file.getName() + ".tmp");
        try (FileOutputStream output = new FileOutputStream(temp)) {
            output.write(config.toString(2).getBytes(StandardCharsets.UTF_8));
            output.getFD().sync();
        }
        temp.setReadable(true, true);
        temp.setWritable(true, true);
        if (file.exists() && !file.delete()) throw new IllegalStateException("无法替换配置");
        if (!temp.renameTo(file)) throw new IllegalStateException("无法写入配置");
        file.setReadable(true, true);
        file.setWritable(true, true);
    }

    private static String activeProvider(JSONObject config) {
        Object model = config.opt("model");
        if (model instanceof JSONObject) {
            return ((JSONObject) model).optString("providerID", "");
        }
        if (model instanceof String) {
            String text = (String) model;
            int slash = text.indexOf('/');
            return slash > 0 ? text.substring(0, slash) : "";
        }
        return "";
    }

    private static String activeModel(JSONObject config) {
        Object model = config.opt("model");
        if (model instanceof JSONObject) {
            return ((JSONObject) model).optString("model", "");
        }
        if (model instanceof String) {
            String text = (String) model;
            int slash = text.indexOf('/');
            return slash > 0 && slash + 1 < text.length() ? text.substring(slash + 1) : "";
        }
        return "";
    }

    private static void copy(File source, File target) throws Exception {
        try (FileInputStream input = new FileInputStream(source);
             FileOutputStream output = new FileOutputStream(target)) {
            byte[] buffer = new byte[8192];
            int read;
            while ((read = input.read(buffer)) > 0) output.write(buffer, 0, read);
        }
    }

    private synchronized String encrypt(String value) {
        try {
            Cipher cipher = Cipher.getInstance(TRANSFORMATION);
            cipher.init(Cipher.ENCRYPT_MODE, key());
            byte[] encrypted = cipher.doFinal(value.getBytes(StandardCharsets.UTF_8));
            byte[] iv = cipher.getIV();
            byte[] combined = new byte[iv.length + encrypted.length];
            System.arraycopy(iv, 0, combined, 0, iv.length);
            System.arraycopy(encrypted, 0, combined, iv.length, encrypted.length);
            return Base64.encodeToString(combined, Base64.NO_WRAP);
        } catch (Throwable failure) {
            Log.e(TAG, "Cannot encrypt API key", failure);
            return null;
        }
    }

    private synchronized String decrypt(String value) {
        try {
            byte[] combined = Base64.decode(value, Base64.NO_WRAP);
            if (combined.length <= GCM_IV_LENGTH) return null;
            byte[] iv = new byte[GCM_IV_LENGTH];
            System.arraycopy(combined, 0, iv, 0, iv.length);
            byte[] encrypted = new byte[combined.length - iv.length];
            System.arraycopy(combined, iv.length, encrypted, 0, encrypted.length);
            Cipher cipher = Cipher.getInstance(TRANSFORMATION);
            cipher.init(Cipher.DECRYPT_MODE, key(), new GCMParameterSpec(GCM_TAG_LENGTH, iv));
            return new String(cipher.doFinal(encrypted), StandardCharsets.UTF_8);
        } catch (Throwable failure) {
            Log.w(TAG, "Cannot decrypt API key", failure);
            return null;
        }
    }

    private synchronized SecretKey key() throws Exception {
        KeyStore store = KeyStore.getInstance("AndroidKeyStore");
        store.load(null);
        if (!store.containsAlias(KEY_ALIAS)) {
            KeyGenerator generator = KeyGenerator.getInstance(
                    KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore");
            generator.init(new KeyGenParameterSpec.Builder(KEY_ALIAS,
                    KeyProperties.PURPOSE_ENCRYPT | KeyProperties.PURPOSE_DECRYPT)
                    .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                    .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                    .build());
            generator.generateKey();
        }
        return ((KeyStore.SecretKeyEntry) store.getEntry(KEY_ALIAS, null)).getSecretKey();
    }
}
