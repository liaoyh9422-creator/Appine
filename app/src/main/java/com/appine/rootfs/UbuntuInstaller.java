package com.appine.rootfs;

import android.content.Context;
import android.system.Os;
import android.util.Log;

import com.appine.core.CaCertHelper;

import org.apache.commons.compress.archivers.tar.TarArchiveEntry;
import org.apache.commons.compress.archivers.tar.TarArchiveInputStream;
import org.json.JSONArray;
import org.json.JSONObject;

import java.io.BufferedInputStream;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.FilterInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.URLEncoder;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.zip.GZIPInputStream;

import okhttp3.OkHttpClient;
import okhttp3.Request;
import okhttp3.Response;
import okhttp3.ResponseBody;

/** Downloads the Ubuntu 24.04 ARM64 OCI layer and turns it into a PRoot rootfs. */
public final class UbuntuInstaller {
    public static final String IMAGE = "ubuntu:24.04";
    private static final String TAG = "UbuntuInstaller";
    private static final String REPO = "library/ubuntu";
    private static final String TAG_NAME = "24.04";
    private static final String MARKER = ".appine-ubuntu";
    private static final int MAX_ATTEMPTS = 2;

    public interface Listener {
        void onProgress(int percent, String message);

        default void onLog(String line) {
        }

        default void onBytes(long done, long total, long bytesPerSecond) {
        }
    }

    private UbuntuInstaller() {
    }

    public static File rootfsDir(Context context) {
        return new File(context.getFilesDir(), "ubuntu-rootfs");
    }

    public static boolean isInstalled(Context context) {
        File rootfs = rootfsDir(context);
        if (!new File(rootfs, MARKER).isFile()) return false;
        File osRelease = new File(rootfs, "etc/os-release");
        if (!osRelease.isFile()) osRelease = new File(rootfs, "usr/lib/os-release");
        return osRelease.isFile() && new File(rootfs, "bin/sh").exists();
    }

    public static void install(Context context, Listener listener) throws Exception {
        install(context, listener, new AtomicBoolean(false));
    }

    public static void install(Context context, Listener listener, AtomicBoolean cancelled) throws Exception {
        if (isInstalled(context)) {
            listener.onProgress(100, "安装完成");
            return;
        }
        File rootfs = rootfsDir(context);
        Log.i(TAG, "install start: " + rootfs.getAbsolutePath());
        File staging = new File(context.getFilesDir(), "ubuntu-rootfs.staging");
        File cache = new File(context.getFilesDir(), "oci-cache");
        deleteTree(staging);
        staging.mkdirs();
        cache.mkdirs();

        OkHttpClient client = new OkHttpClient.Builder()
                .connectTimeout(30, TimeUnit.SECONDS)
                .readTimeout(120, TimeUnit.SECONDS)
                .writeTimeout(120, TimeUnit.SECONDS)
                .callTimeout(20, TimeUnit.MINUTES)
                .followRedirects(true)
                .followSslRedirects(true)
                .build();

        try {
            listener.onProgress(0, "准备中");
            listener.onLog("准备安装 Ubuntu " + IMAGE);
            Image image = resolveImage(client, listener);
            long total = 0;
            for (Layer layer : image.layers) total += Math.max(0, layer.size);
            if (total <= 0) total = 1;
            listener.onLog("镜像 " + image.digest.substring(0, Math.min(19, image.digest.length()))
                    + " · " + image.layers.size() + " 个 layer · " + formatBytes(total));
            long downloaded = 0;
            int layerCount = image.layers.size();

            for (int index = 0; index < layerCount; index++) {
                if (cancelled.get()) throw new IOException("安装已取消");
                Layer layer = image.layers.get(index);
                listener.onProgress(3 + (int) Math.min(67, downloaded * 67 / total),
                        "下载系统 " + (index + 1) + "/" + layerCount);
                File file = downloadLayer(client, image, layer, cache, downloaded, total,
                        listener, cancelled, index, layerCount);
                downloaded += Math.max(layer.size, file.length());
                if (cancelled.get()) throw new IOException("安装已取消");
                extractLayer(file, layer.mediaType, staging, listener, cancelled, index, layerCount);
            }

            if (cancelled.get()) throw new IOException("安装已取消");
            listener.onBytes(0, 0, 0);
            listener.onProgress(95, "准备终端");
            listener.onLog("校验 rootfs");
            validate(staging);
            listener.onLog("写入 DNS 和 CA 证书");
            prepareNetwork(staging);
            writeMarker(staging, image.digest);
            listener.onLog("提交 Ubuntu rootfs");
            deleteTree(rootfs);
            if (!staging.renameTo(rootfs)) {
                throw new IOException("无法提交 Ubuntu RootFS");
            }
            listener.onProgress(100, "安装完成");
            listener.onLog("Ubuntu rootfs 安装完成");
            Log.i(TAG, "Ubuntu rootfs installed at " + rootfs.getAbsolutePath());
        } catch (Throwable failure) {
            deleteTree(staging);
            String message = failure.getMessage() == null ? failure.toString() : failure.getMessage();
            listener.onLog("错误: " + message);
            Log.e(TAG, "Ubuntu installation failed", failure);
            if (failure instanceof Exception) throw (Exception) failure;
            throw new IOException(failure);
        }
    }

    private static Image resolveImage(OkHttpClient client, Listener listener) throws Exception {
        List<Endpoint> endpoints = new ArrayList<>();
        endpoints.add(new Endpoint(
                "DaoCloud",
                "https://docker.m.daocloud.io",
                "https://m.daocloud.io/auth/token",
                "docker.m.daocloud.io"));
        endpoints.add(new Endpoint(
                "Docker Hub",
                "https://registry-1.docker.io",
                "https://auth.docker.io/token",
                "registry.docker.io"));

        Exception last = null;
        for (Endpoint endpoint : endpoints) {
            try {
                listener.onLog("尝试线路 " + endpoint.name);
                return resolveFrom(client, endpoint, listener);
            } catch (Exception failure) {
                last = failure;
                listener.onLog("线路 " + endpoint.name + " 失败: " + shortError(failure));
                Log.w(TAG, "OCI route " + endpoint.name + " failed", failure);
            }
        }
        throw new IOException("Ubuntu 下载线路不可用", last);
    }

    private static Image resolveFrom(OkHttpClient client, Endpoint endpoint, Listener listener) throws Exception {
        String token = fetchToken(client, endpoint);
        String accept = "application/vnd.oci.image.index.v1+json,"
                + "application/vnd.docker.distribution.manifest.list.v2+json,"
                + "application/vnd.oci.image.manifest.v1+json,"
                + "application/vnd.docker.distribution.manifest.v2+json";
        ManifestResponse response = getJson(client,
                endpoint.registry + "/v2/" + REPO + "/manifests/" + TAG_NAME, token, accept);
        JSONObject manifest = response.json;
        String digest = response.digest;

        if (manifest.has("manifests")) {
            JSONArray manifests = manifest.getJSONArray("manifests");
            String arm64 = null;
            for (int i = 0; i < manifests.length(); i++) {
                JSONObject entry = manifests.getJSONObject(i);
                JSONObject platform = entry.optJSONObject("platform");
                if (platform == null) continue;
                if ("linux".equals(platform.optString("os"))
                        && "arm64".equals(platform.optString("architecture"))) {
                    arm64 = entry.optString("digest", "");
                    break;
                }
            }
            if (arm64.isEmpty()) throw new IOException("Ubuntu 镜像没有 linux/arm64");
            digest = arm64;
            response = getJson(client,
                    endpoint.registry + "/v2/" + REPO + "/manifests/" + arm64, token, accept);
            manifest = response.json;
        }

        listener.onLog("获取 linux/arm64 manifest");
        JSONArray layersJson = manifest.optJSONArray("layers");
        if (layersJson == null || layersJson.length() == 0) {
            throw new IOException("Ubuntu OCI manifest 缺少文件系统层");
        }
        List<Layer> layers = new ArrayList<>();
        for (int i = 0; i < layersJson.length(); i++) {
            JSONObject layer = layersJson.getJSONObject(i);
            layers.add(new Layer(
                    layer.getString("digest"),
                    layer.optLong("size", 0L),
                    layer.optString("mediaType", "")));
        }
        return new Image(endpoint, token, digest, layers);
    }

    private static String fetchToken(OkHttpClient client, Endpoint endpoint) throws Exception {
        String scope = URLEncoder.encode("repository:" + REPO + ":pull", "UTF-8");
        String url = endpoint.tokenUrl + "?service=" + URLEncoder.encode(endpoint.service, "UTF-8")
                + "&scope=" + scope;
        ManifestResponse response = getJson(client, url, "", "application/json");
        String token = response.json.optString("token", "");
        if (token.isEmpty()) token = response.json.optString("access_token", "");
        if (token.isEmpty()) throw new IOException("OCI 鉴权没有返回 token");
        return token;
    }

    private static ManifestResponse getJson(OkHttpClient client, String url, String token, String accept) throws Exception {
        Request.Builder builder = new Request.Builder()
                .url(url)
                .header("User-Agent", "Appine/1.0 (Android)");
        if (accept != null && !accept.isEmpty()) builder.header("Accept", accept);
        if (token != null && !token.isEmpty()) builder.header("Authorization", "Bearer " + token);
        try (Response response = client.newCall(builder.build()).execute()) {
            ResponseBody body = response.body();
            if (!response.isSuccessful() || body == null) {
                throw new IOException("OCI 请求失败 HTTP " + response.code() + ": " + url);
            }
            byte[] raw = body.bytes();
            String digest = response.header("Docker-Content-Digest", "");
            if (digest == null || digest.isEmpty()) digest = "sha256:" + sha256(raw);
            return new ManifestResponse(new JSONObject(new String(raw, "UTF-8")), digest);
        }
    }

    private static File downloadLayer(
            OkHttpClient client,
            Image image,
            Layer layer,
            File cache,
            long alreadyDownloaded,
            long total,
            Listener listener,
            AtomicBoolean cancelled,
            int index,
            int layerCount) throws Exception {
        String label = "层 " + (index + 1) + "/" + layerCount;
        String expected = layer.digest.startsWith("sha256:")
                ? layer.digest.substring("sha256:".length())
                : layer.digest;
        if (!expected.matches("[a-fA-F0-9]{64}")) {
            throw new IOException("非法 OCI layer digest");
        }
        File target = new File(cache, "sha256-" + expected.toLowerCase() + ".layer");
        if (target.isFile() && expected.equalsIgnoreCase(sha256(target))) {
            long done = alreadyDownloaded + target.length();
            listener.onProgress(3 + (int) Math.min(67, done * 67 / total),
                    "下载系统 " + (index + 1) + "/" + layerCount);
            listener.onBytes(done, total, 0);
            listener.onLog(label + " 缓存命中");
            return target;
        }
        deleteTree(target);
        File part = new File(cache, target.getName() + ".part");
        deleteTree(part);

        IOException last = null;
        for (int attempt = 1; attempt <= MAX_ATTEMPTS; attempt++) {
            if (cancelled.get()) throw new IOException("安装已取消");
            listener.onLog(label + " 开始下载" + (attempt > 1 ? "（重试 " + attempt + "）" : ""));
            try {
                Request request = new Request.Builder()
                        .url(image.endpoint.registry + "/v2/" + REPO + "/blobs/" + layer.digest)
                        .header("User-Agent", "Appine/1.0 (Android)")
                        .header("Authorization", "Bearer " + image.token)
                        .build();
                try (Response response = client.newCall(request).execute()) {
                    ResponseBody body = response.body();
                    if (!response.isSuccessful() || body == null) {
                        throw new IOException("下载 Ubuntu 层失败 HTTP " + response.code());
                    }
                    listener.onLog(label + " HTTP " + response.code());
                    MessageDigest digest = MessageDigest.getInstance("SHA-256");
                    long current = alreadyDownloaded;
                    long startedAt = System.currentTimeMillis();
                    long startedBytes = alreadyDownloaded;
                    try (InputStream input = new BufferedInputStream(body.byteStream());
                         OutputStream output = new FileOutputStream(part)) {
                        byte[] buffer = new byte[64 * 1024];
                        int read;
                        while ((read = input.read(buffer)) >= 0) {
                            if (cancelled.get()) throw new IOException("安装已取消");
                            if (read == 0) continue;
                            output.write(buffer, 0, read);
                            digest.update(buffer, 0, read);
                            current += read;
                            long elapsed = Math.max(1, System.currentTimeMillis() - startedAt);
                            long speed = Math.max(0, current - startedBytes) * 1000 / elapsed;
                            int percent = 3 + (int) Math.min(67, current * 67 / total);
                            listener.onProgress(percent, "下载系统 " + (index + 1) + "/" + layerCount);
                            listener.onBytes(current, total, speed);
                        }
                    }
                    String actual = hex(digest.digest());
                    if (!expected.equalsIgnoreCase(actual)) {
                        throw new IOException("Ubuntu 层校验失败");
                    }
                    if (!part.renameTo(target)) throw new IOException("无法提交 Ubuntu 层缓存");
                    listener.onLog(label + " 下载完成 · sha256 校验通过");
                    return target;
                }
            } catch (IOException failure) {
                if (cancelled.get()) throw new IOException("安装已取消", failure);
                last = failure;
                listener.onLog(label + " 下载失败: " + shortError(failure));
                deleteTree(part);
            }
        }
        throw last == null ? new IOException("Ubuntu 层下载失败") : last;
    }

    private static void extractLayer(
            File layer,
            String mediaType,
            File destination,
            Listener listener,
            AtomicBoolean cancelled,
            int index,
            int layerCount) throws Exception {
        String label = "层 " + (index + 1) + "/" + layerCount;
        long layerSize = Math.max(1, layer.length());
        int base = 70 + (int) ((index * 25L) / layerCount);
        int end = 70 + (int) (((index + 1L) * 25L) / layerCount);
        listener.onLog(label + " 开始解压");
        listener.onProgress(base, "解压系统 " + (index + 1) + "/" + layerCount);
        listener.onBytes(0, 0, 0);

        CountingInputStream counting = new CountingInputStream(
                new BufferedInputStream(new FileInputStream(layer)));
        InputStream raw = counting;
        boolean gzip = (mediaType != null && mediaType.contains("gzip")) || isGzip(layer);
        InputStream input = gzip ? new GZIPInputStream(raw) : raw;
        String root = destination.getAbsolutePath();
        long lastReport = 0;
        try (TarArchiveInputStream tar = new TarArchiveInputStream(input)) {
            TarArchiveEntry entry;
            while ((entry = tar.getNextTarEntry()) != null) {
                if (cancelled.get()) throw new IOException("安装已取消");
                String name = entry.getName().replace('\\', '/');
                while (name.startsWith("./")) name = name.substring(2);
                while (name.startsWith("/")) name = name.substring(1);
                if (name.isEmpty()) continue;
                if (name.contains("..")) continue;
                File target = new File(destination, name).getAbsoluteFile();
                if (!target.getPath().startsWith(root + File.separator)) continue;
                String baseName = target.getName();
                File parent = target.getParentFile();

                if (".wh..wh..opq".equals(baseName)) {
                    deleteChildren(parent);
                    continue;
                }
                if (baseName.startsWith(".wh.")) {
                    deleteTree(new File(parent, baseName.substring(4)));
                    continue;
                }

                if (entry.isDirectory()) {
                    target.mkdirs();
                    applyMode(target, entry.getMode());
                } else if (entry.isSymbolicLink()) {
                    if (parent != null) parent.mkdirs();
                    deleteTree(target);
                    Os.symlink(toRelativeLink(destination, target, entry.getLinkName()), target.getAbsolutePath());
                } else if (entry.isLink()) {
                    if (parent != null) parent.mkdirs();
                    deleteTree(target);
                    File source = new File(destination, entry.getLinkName().replaceFirst("^/", "")).getAbsoluteFile();
                    if (source.isFile()) copyFile(source, target);
                } else if (entry.isFile()) {
                    if (parent != null) parent.mkdirs();
                    deleteTree(target);
                    try (OutputStream output = new FileOutputStream(target)) {
                        byte[] buffer = new byte[64 * 1024];
                        long remaining = entry.getSize();
                        while (remaining > 0) {
                            if (cancelled.get()) throw new IOException("安装已取消");
                            int want = (int) Math.min(buffer.length, remaining);
                            int read = tar.read(buffer, 0, want);
                            if (read < 0) break;
                            output.write(buffer, 0, read);
                            remaining -= read;
                        }
                    }
                    applyMode(target, entry.getMode());
                }
                long now = System.currentTimeMillis();
                if (now - lastReport >= 250) {
                    int progress = base + (int) ((end - base)
                            * Math.min(1.0, counting.count() / (double) layerSize));
                    listener.onProgress(Math.min(94, progress),
                            "解压系统 " + (index + 1) + "/" + layerCount);
                    lastReport = now;
                }
            }
        }
        ensureDirectories(destination);
        listener.onProgress(end, "解压系统 " + (index + 1) + "/" + layerCount);
        listener.onLog(label + " 解压完成");
    }

    private static String formatBytes(long bytes) {
        if (bytes >= 1024L * 1024L * 1024L) {
            return String.format(java.util.Locale.US, "%.2f GB", bytes / (1024.0 * 1024.0 * 1024.0));
        }
        if (bytes >= 1024L * 1024L) {
            return String.format(java.util.Locale.US, "%.1f MB", bytes / (1024.0 * 1024.0));
        }
        return String.format(java.util.Locale.US, "%.0f KB", bytes / 1024.0);
    }

    private static String shortError(Throwable failure) {
        String message = failure == null || failure.getMessage() == null
                ? String.valueOf(failure) : failure.getMessage();
        message = message.replace('\n', ' ').trim();
        return message.length() <= 160 ? message : message.substring(0, 160) + "…";
    }

    private static final class CountingInputStream extends FilterInputStream {
        private long count;

        CountingInputStream(InputStream input) {
            super(input);
        }

        long count() {
            return count;
        }

        @Override
        public int read() throws IOException {
            int value = super.read();
            if (value >= 0) count++;
            return value;
        }

        @Override
        public int read(byte[] buffer, int offset, int length) throws IOException {
            int read = super.read(buffer, offset, length);
            if (read > 0) count += read;
            return read;
        }

        @Override
        public long skip(long count) throws IOException {
            long skipped = super.skip(count);
            if (skipped > 0) this.count += skipped;
            return skipped;
        }
    }

    private static boolean isGzip(File file) {
        try (InputStream input = new FileInputStream(file)) {
            int first = input.read();
            int second = input.read();
            return first == 0x1f && second == 0x8b;
        } catch (IOException ignored) {
            return false;
        }
    }

    private static void validate(File rootfs) throws IOException {
        File osRelease = new File(rootfs, "etc/os-release");
        if (!osRelease.isFile()) osRelease = new File(rootfs, "usr/lib/os-release");
        if (!osRelease.isFile()) throw new IOException("Ubuntu RootFS 缺少 os-release");
        if (!new File(rootfs, "bin/sh").exists()) throw new IOException("Ubuntu RootFS 缺少 /bin/sh");
    }

    private static void prepareNetwork(File rootfs) {
        File resolv = new File(rootfs, "etc/resolv.conf");
        if (resolv.exists()) deleteTree(resolv);
        CaCertHelper.setupNetworkConfig(rootfs, null);
        CaCertHelper.setupCaCertificates(rootfs);
    }

    private static void writeMarker(File rootfs, String digest) throws IOException {
        File marker = new File(rootfs, MARKER);
        try (FileOutputStream output = new FileOutputStream(marker)) {
            output.write((IMAGE + "\n" + digest + "\n").getBytes("UTF-8"));
        }
    }

    private static String toRelativeLink(File rootfs, File target, String link) {
        if (link == null || !link.startsWith("/")) return link == null ? "" : link;
        File absolute = new File(rootfs, link.substring(1)).getAbsoluteFile();
        String[] parent = target.getParentFile().getAbsolutePath().split(File.separator);
        String[] child = absolute.getAbsolutePath().split(File.separator);
        int common = 0;
        while (common < parent.length && common < child.length && parent[common].equals(child[common])) common++;
        StringBuilder result = new StringBuilder();
        for (int i = common; i < parent.length; i++) {
            if (parent[i].isEmpty()) continue;
            if (result.length() > 0) result.append('/');
            result.append("..");
        }
        for (int i = common; i < child.length; i++) {
            if (child[i].isEmpty()) continue;
            if (result.length() > 0) result.append('/');
            result.append(child[i]);
        }
        return result.length() == 0 ? "." : result.toString();
    }

    private static void applyMode(File file, int mode) {
        if (mode <= 0) return;
        file.setReadable((mode & 0444) != 0, false);
        file.setWritable((mode & 0222) != 0, false);
        file.setExecutable((mode & 0111) != 0, false);
    }

    private static void ensureDirectories(File rootfs) {
        File[] children = rootfs.listFiles();
        if (children == null) return;
        for (File child : children) {
            if (isSymlink(child)) continue;
            if (child.isDirectory()) {
                child.setReadable(true, true);
                child.setWritable(true, true);
                child.setExecutable(true, true);
                ensureDirectories(child);
            }
        }
    }

    private static void deleteChildren(File directory) {
        if (directory == null) return;
        File[] children = directory.listFiles();
        if (children == null) return;
        for (File child : children) deleteTree(child);
    }

    private static void deleteTree(File file) {
        if (file == null || !file.exists() && !isSymlink(file)) return;
        if (isSymlink(file)) {
            file.delete();
            return;
        }
        if (file.isDirectory()) {
            File[] children = file.listFiles();
            if (children != null) for (File child : children) deleteTree(child);
        }
        file.delete();
    }

    private static boolean isSymlink(File file) {
        try {
            return !file.getCanonicalPath().equals(file.getAbsolutePath());
        } catch (IOException ignored) {
            return false;
        }
    }

    private static void copyFile(File source, File target) throws IOException {
        try (InputStream input = new FileInputStream(source);
             OutputStream output = new FileOutputStream(target)) {
            byte[] buffer = new byte[64 * 1024];
            int read;
            while ((read = input.read(buffer)) >= 0) {
                if (read > 0) output.write(buffer, 0, read);
            }
        }
    }

    private static String sha256(File file) throws Exception {
        MessageDigest digest = MessageDigest.getInstance("SHA-256");
        try (InputStream input = new FileInputStream(file)) {
            byte[] buffer = new byte[64 * 1024];
            int read;
            while ((read = input.read(buffer)) >= 0) {
                if (read > 0) digest.update(buffer, 0, read);
            }
        }
        return hex(digest.digest());
    }

    private static String sha256(byte[] data) throws Exception {
        return hex(MessageDigest.getInstance("SHA-256").digest(data));
    }

    private static String hex(byte[] bytes) {
        StringBuilder result = new StringBuilder(bytes.length * 2);
        for (byte value : bytes) result.append(String.format("%02x", value));
        return result.toString();
    }

    private static final class Endpoint {
        final String name;
        final String registry;
        final String tokenUrl;
        final String service;

        Endpoint(String name, String registry, String tokenUrl, String service) {
            this.name = name;
            this.registry = registry;
            this.tokenUrl = tokenUrl;
            this.service = service;
        }
    }

    private static final class Layer {
        final String digest;
        final long size;
        final String mediaType;

        Layer(String digest, long size, String mediaType) {
            this.digest = digest;
            this.size = size;
            this.mediaType = mediaType;
        }
    }

    private static final class Image {
        final Endpoint endpoint;
        final String token;
        final String digest;
        final List<Layer> layers;

        Image(Endpoint endpoint, String token, String digest, List<Layer> layers) {
            this.endpoint = endpoint;
            this.token = token;
            this.digest = digest;
            this.layers = layers;
        }
    }

    private static final class ManifestResponse {
        final JSONObject json;
        final String digest;

        ManifestResponse(JSONObject json, String digest) {
            this.json = json;
            this.digest = digest;
        }
    }
}
