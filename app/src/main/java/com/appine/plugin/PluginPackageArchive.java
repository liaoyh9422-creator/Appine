package com.appine.plugin;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.HashSet;
import java.util.Set;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;

/** Safe bounded inspection/extraction for .appplugin ZIP files. */
public final class PluginPackageArchive {
    public static final long MAX_MANIFEST = 1024 * 1024L;
    public static final long MAX_BYTES = 8L * 1024 * 1024 * 1024;
    public static final int MAX_ENTRIES = 20_001;

    public interface Progress {
        void onProgress(long bytes, String entry);
    }

    public interface Cancel {
        boolean cancelled();
    }

    private PluginPackageArchive() {
    }

    private static String entryName(String raw) {
        String name = raw.endsWith("/") ? raw.substring(0, raw.length() - 1) : raw;
        if (name.isEmpty() || name.startsWith("/") || name.contains("\\")
                || name.contains(":") || name.contains("\u0000")) {
            throw new IllegalArgumentException("插件包包含不安全路径");
        }
        for (String part : name.split("/")) {
            if (part.isEmpty() || ".".equals(part) || "..".equals(part)) {
                throw new IllegalArgumentException("插件包包含不安全路径");
            }
        }
        if (!"manifest.json".equals(name) && !"payload".equals(name) && !name.startsWith("payload/")) {
            throw new IllegalArgumentException("插件包只允许 manifest.json 与 payload/");
        }
        return name;
    }

    public static PluginManifest inspect(InputStream input) throws Exception {
        String text = null;
        try (ZipInputStream zip = new ZipInputStream(input)) {
            ZipEntry entry;
            while ((entry = zip.getNextEntry()) != null) {
                String name = entryName(entry.getName());
                if ("manifest.json".equals(name) && !entry.isDirectory()) {
                    text = readManifest(zip);
                    break;
                }
            }
        }
        if (text == null) throw new IllegalArgumentException("插件包缺少 manifest.json");
        return PluginManifest.parse(text);
    }

    public static PluginManifest extract(InputStream input, File staging, Progress progress, Cancel cancel)
            throws Exception {
        if (!staging.mkdirs() && !staging.isDirectory()) throw new IllegalStateException("无法创建导入目录");
        File root = staging.getCanonicalFile();
        String manifestText = null;
        long bytes = 0;
        int entries = 0;
        long lastReport = 0;
        Set<String> names = new HashSet<>();
        try (ZipInputStream zip = new ZipInputStream(input)) {
            ZipEntry entry;
            byte[] buffer = new byte[64 * 1024];
            while ((entry = zip.getNextEntry()) != null) {
                if (cancel != null && cancel.cancelled()) throw new InterruptedException("已取消");
                String name = entryName(entry.getName());
                if (!names.add(name) || ++entries > MAX_ENTRIES) {
                    throw new IllegalArgumentException("插件包条目重复或过多");
                }
                if (entry.isDirectory()) continue;
                if ("manifest.json".equals(name)) {
                    manifestText = readManifest(zip);
                    bytes += manifestText.getBytes(StandardCharsets.UTF_8).length;
                    continue;
                }
                File target = new File(staging, name);
                if (!target.getCanonicalFile().toPath().startsWith(root.toPath())) {
                    throw new IllegalArgumentException("插件路径越界");
                }
                File parent = target.getParentFile();
                if (parent != null && !parent.mkdirs() && !parent.isDirectory()) {
                    throw new IllegalStateException("无法创建目录：" + parent);
                }
                try (FileOutputStream output = new FileOutputStream(target)) {
                    int read;
                    while ((read = zip.read(buffer)) >= 0) {
                        if (cancel != null && cancel.cancelled()) throw new InterruptedException("已取消");
                        bytes += read;
                        if (bytes > MAX_BYTES) throw new IllegalArgumentException("插件包超过大小限制");
                        output.write(buffer, 0, read);
                        if (progress != null && bytes - lastReport >= 4L * 1024 * 1024) {
                            lastReport = bytes;
                            progress.onProgress(bytes, name);
                        }
                    }
                }
            }
        }
        if (manifestText == null) throw new IllegalArgumentException("插件包缺少 manifest.json");
        PluginManifest manifest = PluginManifest.parse(manifestText);
        try (FileOutputStream output = new FileOutputStream(new File(staging, "manifest.json"))) {
            output.write(manifestText.getBytes(StandardCharsets.UTF_8));
        }
        File payload = new File(staging, "payload");
        if (!payload.exists()) payload.mkdirs();
        if (progress != null) progress.onProgress(bytes, "校验完成");
        return manifest;
    }

    private static String readManifest(InputStream input) throws Exception {
        ByteArrayOutputStream output = new ByteArrayOutputStream();
        byte[] buffer = new byte[8192];
        int read;
        while ((read = input.read(buffer)) >= 0) {
            if (output.size() + read > MAX_MANIFEST) throw new IllegalArgumentException("manifest.json 过大");
            output.write(buffer, 0, read);
        }
        return new String(output.toByteArray(), StandardCharsets.UTF_8);
    }
}
