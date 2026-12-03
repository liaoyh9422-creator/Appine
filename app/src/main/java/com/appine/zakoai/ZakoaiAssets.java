package com.appine.zakoai;

import android.content.Context;
import android.content.pm.PackageInfo;

import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.OutputStream;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;

/**
 * Extracts the bundled zakoai-proxy binary and console assets into app-private storage.
 * The APK asset is a plain zip so long frontend asset names and nested directories are safe.
 */
public final class ZakoaiAssets {
    private static final String ASSET = "zakoai/zakoai-proxy.zip";
    private static final String BINARY = "zakoai-proxy";
    private static final String WEB_INDEX = "web/dist/index.html";
    private static final String MARKER = ".extracted";
    private static final Object LOCK = new Object();

    private ZakoaiAssets() {
    }

    public static File root(Context context) {
        return new File(new File(context.getFilesDir(), "zakoai"), "runtime");
    }

    /** Persistent zakoai data (SQLite + master.key); never touched by asset upgrades. */
    public static File dataRoot(Context context) {
        return new File(new File(context.getFilesDir(), "zakoai"), "data");
    }

    public static File ensureExtracted(Context context) throws IOException {
        synchronized (LOCK) {
            File root = root(context);
            long installedAt = packageUpdateTime(context);
            File marker = new File(root, MARKER);
            if (isReady(root) && marker.isFile()
                    && marker.lastModified() + 2_000L >= installedAt) {
                return root;
            }

            File staging = new File(context.getFilesDir(), "zakoai.tmp");
            deleteTree(staging);
            if (!staging.mkdirs()) throw new IOException("无法创建 zakoai 临时目录");
            File rootParent = root.getParentFile();
            if (rootParent != null) rootParent.mkdirs();
            dataRoot(context).mkdirs();
            try (ZipInputStream zip = new ZipInputStream(context.getAssets().open(ASSET))) {
                ZipEntry entry;
                while ((entry = zip.getNextEntry()) != null) {
                    String name = entry.getName();
                    if (name == null || name.isEmpty()) continue;
                    File out = new File(staging, name);
                    String base = staging.getCanonicalPath();
                    String path = out.getCanonicalPath();
                    if (!path.equals(base) && !path.startsWith(base + File.separator)) {
                        throw new IOException("非法 zakoai 资源路径: " + name);
                    }
                    if (entry.isDirectory()) {
                        out.mkdirs();
                        continue;
                    }
                    File parent = out.getParentFile();
                    if (parent != null) parent.mkdirs();
                    try (OutputStream output = new FileOutputStream(out)) {
                        byte[] buffer = new byte[64 * 1024];
                        int read;
                        while ((read = zip.read(buffer)) != -1) {
                            output.write(buffer, 0, read);
                        }
                    }
                }
            }
            File binary = new File(staging, BINARY);
            if (!binary.isFile()) throw new IOException("zakoai 二进制缺失");
            if (!binary.setExecutable(true, false)) {
                throw new IOException("无法设置 zakoai 可执行权限");
            }
            deleteTree(root);
            if (!staging.renameTo(root)) throw new IOException("无法提交 zakoai 资源");
            if (!isReady(root)) throw new IOException("zakoai 资源不完整");
            File installed = new File(root, MARKER);
            if (!installed.createNewFile()) {
                installed.setLastModified(System.currentTimeMillis());
            }
            installed.setLastModified(System.currentTimeMillis());
            return root;
        }
    }

    private static boolean isReady(File root) {
        return new File(root, BINARY).isFile()
                && new File(root, WEB_INDEX).isFile();
    }

    private static long packageUpdateTime(Context context) {
        try {
            PackageInfo info = context.getPackageManager()
                    .getPackageInfo(context.getPackageName(), 0);
            return info.lastUpdateTime;
        } catch (Throwable ignored) {
            return 0L;
        }
    }

    private static void deleteTree(File file) {
        if (file == null || !file.exists()) return;
        if (file.isDirectory()) {
            File[] children = file.listFiles();
            if (children != null) {
                for (File child : children) deleteTree(child);
            }
        }
        file.delete();
    }
}
