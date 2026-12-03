package com.appine.core;

import android.content.Context;
import android.util.Log;

import java.io.File;
import java.io.IOException;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * Minimal PRoot launcher for the Ubuntu rootfs installed by the OCI installer.
 * No bundled Alpine/glibc assets: the rootfs is the Ubuntu filesystem.
 */
public class PRootEngine {
    private static final String TAG = "PRootEngine";

    private final Context context;
    private final File filesDir;
    private final File rootfsDir;
    private final File tmpDir;
    private final List<String> customDnsServers = new ArrayList<>();

    private String nativeLibDir;
    private String prootPath;
    private String loaderPath;
    private boolean initialized = false;

    public PRootEngine(Context context) {
        this(context, context.getFilesDir());
    }

    public PRootEngine(Context context, File baseDir) {
        this.context = context.getApplicationContext();
        this.filesDir = baseDir;
        this.rootfsDir = new File(baseDir, "ubuntu-rootfs");
        this.tmpDir = new File(baseDir, "tmp");
        this.tmpDir.mkdirs();
    }

    public void setCustomDnsServers(List<String> dnsServers) {
        customDnsServers.clear();
        if (dnsServers != null) customDnsServers.addAll(dnsServers);
    }

    public synchronized boolean initialize() {
        if (!probeNativeLibs()) {
            Log.e(TAG, "PRoot native libraries are missing");
            return false;
        }
        if (!isUbuntuRootfs()) {
            Log.w(TAG, "Ubuntu rootfs is not installed yet");
            return false;
        }
        setupRootfs();
        initialized = true;
        return true;
    }

    public boolean isInitialized() {
        return initialized;
    }

    public boolean isUbuntuRootfs() {
        File osRelease = new File(rootfsDir, "etc/os-release");
        if (!osRelease.isFile()) osRelease = new File(rootfsDir, "usr/lib/os-release");
        return osRelease.isFile() && new File(rootfsDir, "bin/sh").exists();
    }

    public PRootProcess launch(PRootConfig config) throws IOException {
        if (!initialized && !initialize()) {
            throw new IllegalStateException("PRoot 初始化失败：Ubuntu RootFS 尚未安装");
        }
        ProcessBuilder builder = new ProcessBuilder(buildCommandLine(config));
        builder.redirectErrorStream(config.isRedirectErrorStream());
        builder.environment().clear();
        builder.environment().putAll(buildEnvironment(config));
        return new PRootProcess(builder.start());
    }

    public List<String> buildCommandLine(PRootConfig config) {
        List<String> command = new ArrayList<>();
        command.add(prootPath);
        if (config.isKillOnExit()) command.add("--kill-on-exit");
        command.add("--link2symlink");
        command.add("--sysvipc");
        if (config.isFakeRoot()) command.add("--root-id");
        command.add("-r");
        command.add(rootfsDir.getAbsolutePath());

        addBind(command, "/dev");
        addBind(command, "/proc");
        addBind(command, "/sys");
        if (new File("/system").exists()) addBind(command, "/system");
        addBind(command, filesDir.getAbsolutePath() + ":/app");
        addBind(command, tmpDir.getAbsolutePath() + ":/tmp");

        for (String bind : config.getBindMounts()) {
            if (bind != null && !bind.trim().isEmpty()) {
                ensureGuestMountPoint(bind.trim());
                command.add("-b");
                command.add(bind.trim());
            }
        }

        command.add("-w");
        command.add(config.getWorkDir());

        if (config.getHostExecutableFile() != null) {
            File hostFile = config.getHostExecutableFile();
            hostFile.setExecutable(true, false);
            String guest = "/usr/local/bin/" + hostFile.getName();
            addBind(command, hostFile.getAbsolutePath() + ":" + guest);
            command.add(guest);
        } else {
            command.add(config.getExecutable());
        }
        command.addAll(config.getArgs());
        Log.d(TAG, "bindMounts=" + config.getBindMounts());
        return command;
    }

    public Map<String, String> buildEnvironment(PRootConfig config) {
        Map<String, String> environment = new HashMap<>();
        if (nativeLibDir != null) environment.put("LD_LIBRARY_PATH", nativeLibDir);
        if (loaderPath != null) environment.put("PROOT_LOADER", loaderPath);
        environment.put("PROOT_TMP_DIR", tmpDir.getAbsolutePath());
        environment.put("TMPDIR", "/tmp");
        environment.put("HOME", "/root");
        environment.put("USER", "root");
        environment.put("PATH", "/app/bin:/root/.local/bin:/usr/local/sbin:/usr/local/bin:/usr/sbin:/usr/bin:/sbin:/bin:/system/bin");
        environment.put("TERM", "xterm-256color");
        // Interactive prompt: ~/$ with a colour accent. bash expands \w to ~ inside $HOME.
        environment.put("PS1", "\\[\\e[38;5;44m\\]\\w\\[\\e[0m\\] "
                + "\\[\\e[38;5;213m\\]$\\[\\e[0m\\] ");
        environment.put("LANG", "C.UTF-8");
        environment.put("LC_ALL", "C.UTF-8");
        environment.put("GODEBUG", "netdns=go");
        environment.put("SSL_CERT_FILE", "/etc/ssl/certs/ca-certificates.crt");
        environment.put("SSL_CERT_DIR", "/etc/ssl/certs");
        // Android and glibc spell manual GMT offsets with opposite signs.
        environment.put("TZ", TimeZones.envId());
        environment.putAll(config.getEnvVars());
        return environment;
    }

    private void addBind(List<String> command, String bind) {
        command.add("-b");
        command.add(bind);
    }

    /** PRoot needs the guest mount point to exist; create it inside the rootfs. */
    private void ensureGuestMountPoint(String bind) {
        int colon = bind.indexOf(':');
        if (colon < 0) return;
        String guest = bind.substring(colon + 1).trim();
        if (!guest.startsWith("/") || "/".equals(guest)) return;
        try {
            File root = rootfsDir.getCanonicalFile();
            File dir = new File(root, guest).getCanonicalFile();
            if (!dir.getPath().equals(root.getPath())
                    && !dir.getPath().startsWith(root.getPath() + File.separator)) return;
            File current = root;
            for (String segment : guest.split("/")) {
                if (segment.isEmpty()) continue;
                current = new File(current, segment);
                if (current.exists()) {
                    current.setReadable(true, false);
                    current.setWritable(true, false);
                    current.setExecutable(true, false);
                } else {
                    current.mkdirs();
                }
            }
        } catch (Throwable ignored) {
        }
    }

    private boolean probeNativeLibs() {
        prootPath = getNativeLib("libproot.so");
        loaderPath = getNativeLib("libloader.so");
        Log.d(TAG, "PRoot=" + prootPath + ", loader=" + loaderPath);
        return prootPath != null && loaderPath != null;
    }

    public String getNativeLib(String name) {
        nativeLibDir = context.getApplicationInfo().nativeLibraryDir;
        File file = new File(nativeLibDir, name);
        if (file.exists()) return file.getAbsolutePath();

        String dataDir = context.getApplicationInfo().dataDir;
        String[] alternatives = {
                nativeLibDir.replace("arm64", "arm64-v8a"),
                nativeLibDir.replace("arm64-v8a", "arm64"),
                dataDir + "/lib/arm64-v8a",
                dataDir + "/lib/arm64",
                dataDir + "/lib"
        };
        for (String directory : alternatives) {
            File alternative = new File(directory, name);
            if (alternative.exists()) {
                nativeLibDir = directory;
                return alternative.getAbsolutePath();
            }
        }
        return null;
    }

    private void setupRootfs() {
        new File(rootfsDir, "tmp").mkdirs();
        new File(rootfsDir, "root").mkdirs();
        CaCertHelper.setupNetworkConfig(rootfsDir, customDnsServers);
        CaCertHelper.setupCaCertificates(rootfsDir);
    }

    public File getRootfsDir() { return rootfsDir; }
    public File getFilesDir() { return filesDir; }
    public File getTmpDir() { return tmpDir; }
    public String getProotPath() { return prootPath; }
    public String getLoaderPath() { return loaderPath; }
}
