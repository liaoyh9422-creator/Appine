package com.appine.storage;

import android.content.Context;
import android.util.Log;

import com.appine.core.PRootConfig;

import java.io.File;
import java.util.ArrayList;
import java.util.List;

/**
 * Resolves the bindings that are active for this launch, mirroring TaiXu:
 * shared storage overrides Download/Documents; invalid custom rows are skipped.
 */
public final class StorageMountResolver {
    private static final String TAG = "AppineStorageMount";

    private StorageMountResolver() {
    }

    public static List<StorageMountBinding> resolve(Context context) {
        StorageMountStore store = StorageMountStore.get(context);
        List<StorageMountBinding> result = new ArrayList<>();
        boolean shared = store.isSharedStorageEnabled();
        File sharedDir = new File(StorageMountBinding.SHARED_STORAGE_ROOT);
        if (shared && sharedDir.isDirectory() && sharedDir.canRead()) {
            result.add(new StorageMountBinding("system-shared", "共享存储",
                    StorageMountBinding.SHARED_STORAGE_ROOT, "/sdcard", true, true));
        }
        File downloadDir = new File(StorageMountBinding.SHARED_STORAGE_ROOT, "Download");
        if (!shared && store.isDownloadEnabled() && downloadDir.isDirectory() && downloadDir.canRead()) {
            result.add(new StorageMountBinding("system-download", "下载",
                    downloadDir.getAbsolutePath(), "/sdcard/Download", true, true));
        }
        File documentsDir = new File(StorageMountBinding.SHARED_STORAGE_ROOT, "Documents");
        if (!shared && store.isDocumentsEnabled() && documentsDir.isDirectory() && documentsDir.canRead()) {
            result.add(new StorageMountBinding("system-documents", "文档",
                    documentsDir.getAbsolutePath(), "/sdcard/Documents", true, true));
        }
        for (StorageMountBinding binding : store.customBindings()) {
            if (!binding.enabled) continue;
            String error = StorageMountBinding.validationError(binding);
            if (error != null) {
                Log.w(TAG, "Ignoring invalid mount " + binding.id + ": " + error);
                continue;
            }
            try {
                File host = new File(binding.hostPath).getCanonicalFile();
                if (!host.isDirectory() || !host.canRead()) {
                    Log.w(TAG, "Skipping unreadable mount host: " + binding.hostPath);
                    continue;
                }
                String guest = StorageMountBinding.normalizeGuestPath(binding.guestPath);
                if (guest == null) continue;
                result.add(new StorageMountBinding(binding.id, binding.name,
                        host.getAbsolutePath(), guest, true, false));
            } catch (Throwable failure) {
                Log.w(TAG, "Skipping mount " + binding.id, failure);
            }
        }
        return result;
    }

    /** Adds every active binding to a PRoot command. */
    public static void apply(Context context, PRootConfig.Builder builder) {
        for (StorageMountBinding binding : resolve(context)) {
            builder.addBind(binding.hostPath, binding.guestPath);
        }
    }
}
