package com.appine.storage;

import android.content.Context;
import android.content.SharedPreferences;
import android.util.Log;

import org.json.JSONArray;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.List;
import java.util.UUID;

/** Persists system mount toggles and custom bindings in SharedPreferences. */
public final class StorageMountStore {
    private static final String TAG = "AppineStorageMount";
    private static final String PREFS = "appine_storage_mounts";
    private static final String KEY_DOWNLOAD = "mount_download_enabled";
    private static final String KEY_DOCUMENTS = "mount_documents_enabled";
    private static final String KEY_SHARED = "mount_shared_storage_enabled";
    private static final String KEY_CUSTOM = "custom_bindings";

    private static volatile StorageMountStore instance;

    private final SharedPreferences prefs;

    private StorageMountStore(Context context) {
        prefs = context.getApplicationContext().getSharedPreferences(PREFS, Context.MODE_PRIVATE);
    }

    public static StorageMountStore get(Context context) {
        if (instance == null) {
            synchronized (StorageMountStore.class) {
                if (instance == null) instance = new StorageMountStore(context);
            }
        }
        return instance;
    }

    public boolean isDownloadEnabled() {
        return prefs.getBoolean(KEY_DOWNLOAD, true);
    }

    public boolean isDocumentsEnabled() {
        return prefs.getBoolean(KEY_DOCUMENTS, true);
    }

    public boolean isSharedStorageEnabled() {
        return prefs.getBoolean(KEY_SHARED, false);
    }

    public void setDownloadEnabled(boolean enabled) {
        prefs.edit().putBoolean(KEY_DOWNLOAD, enabled).apply();
    }

    public void setDocumentsEnabled(boolean enabled) {
        prefs.edit().putBoolean(KEY_DOCUMENTS, enabled).apply();
    }

    public void setSharedStorageEnabled(boolean enabled) {
        prefs.edit().putBoolean(KEY_SHARED, enabled).apply();
    }

    public synchronized List<StorageMountBinding> customBindings() {
        List<StorageMountBinding> result = new ArrayList<>();
        String raw = prefs.getString(KEY_CUSTOM, "[]");
        try {
            JSONArray array = new JSONArray(raw == null ? "[]" : raw);
            for (int i = 0; i < array.length(); i++) {
                JSONObject item = array.optJSONObject(i);
                if (item == null) continue;
                try {
                    result.add(new StorageMountBinding(
                            item.optString("id"),
                            item.optString("name"),
                            item.optString("hostPath"),
                            item.optString("guestPath"),
                            item.optBoolean("enabled", true),
                            item.optBoolean("isSystemDefault", false)));
                } catch (Throwable failure) {
                    Log.w(TAG, "Skipping malformed mount binding", failure);
                }
            }
        } catch (Throwable failure) {
            Log.w(TAG, "Cannot read custom mount bindings", failure);
        }
        Collections.sort(result, new Comparator<StorageMountBinding>() {
            @Override
            public int compare(StorageMountBinding a, StorageMountBinding b) {
                return (a.name == null ? "" : a.name).compareToIgnoreCase(
                        b.name == null ? "" : b.name);
            }
        });
        return result;
    }

    /** Adds a custom binding; returns null on success, otherwise the validation error. */
    public synchronized String addCustom(String name, String hostPath, String guestPath) {
        String guest = guestPath == null ? "" : guestPath.trim();
        if (!guest.startsWith("/")) guest = "/" + guest;
        StorageMountBinding binding = new StorageMountBinding(
                UUID.randomUUID().toString(),
                name == null || name.trim().isEmpty() ? "自定义挂载" : name.trim(),
                hostPath == null ? "" : hostPath.trim(),
                guest,
                true,
                false);
        String error = StorageMountBinding.validationError(binding);
        if (error != null) return error;
        List<StorageMountBinding> all = customBindings();
        all.add(binding);
        save(all);
        return null;
    }

    public synchronized void removeCustom(String id) {
        List<StorageMountBinding> all = customBindings();
        for (int i = all.size() - 1; i >= 0; i--) {
            StorageMountBinding binding = all.get(i);
            if (binding.id.equals(id) && !binding.isSystemDefault) all.remove(i);
        }
        save(all);
    }

    public synchronized void setCustomEnabled(String id, boolean enabled) {
        List<StorageMountBinding> all = customBindings();
        for (int i = 0; i < all.size(); i++) {
            StorageMountBinding binding = all.get(i);
            if (binding.id.equals(id)) {
                all.set(i, new StorageMountBinding(binding.id, binding.name,
                        binding.hostPath, binding.guestPath, enabled, binding.isSystemDefault));
            }
        }
        save(all);
    }

    private void save(List<StorageMountBinding> bindings) {
        JSONArray array = new JSONArray();
        for (StorageMountBinding binding : bindings) {
            try {
                JSONObject item = new JSONObject();
                item.put("id", binding.id);
                item.put("name", binding.name);
                item.put("hostPath", binding.hostPath);
                item.put("guestPath", binding.guestPath);
                item.put("enabled", binding.enabled);
                item.put("isSystemDefault", binding.isSystemDefault);
                array.put(item);
            } catch (Throwable failure) {
                Log.w(TAG, "Cannot encode mount binding", failure);
            }
        }
        prefs.edit().putString(KEY_CUSTOM, array.toString()).apply();
    }
}
