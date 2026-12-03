package com.appine.rootfs;

import android.content.Context;

import com.appine.ubuntu.UbuntuShell;

import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.io.OutputStream;

/**
 * Ships the small set of runtime packages that Appine's own features need (adb, curl,
 * OpenSSH, zip) inside the APK and installs them into the Ubuntu rootfs once. This makes
 * the "更多" features work out of the box without apt or a separate plugin.
 */
public final class RuntimePackInstaller {
    private static final String TAG = "AppineRuntimePack";
    private static final String ASSET_DIR = "runtime-debs";
    private static final String GUEST_DIR = "/app/runtime-debs";
    private static final String MARKER = "etc/appine-runtime.version";
    private static final String VERSION = "3";
    private static final Object LOCK = new Object();

    public interface Listener {
        void onProgress(int percent, String message);

        default void onLog(String line) {
        }
    }

    private RuntimePackInstaller() {
    }

    public static boolean isInstalled(Context context) {
        if (!UbuntuInstaller.isInstalled(context)) return false;
        File marker = new File(UbuntuInstaller.rootfsDir(context), MARKER);
        if (!marker.isFile()) return false;
        try (InputStream input = new FileInputStream(marker)) {
            byte[] bytes = new byte[32];
            int read = input.read(bytes);
            if (read <= 0) return false;
            String value = new String(bytes, 0, read, "UTF-8").trim();
            return VERSION.equals(value);
        } catch (Throwable ignored) {
            return false;
        }
    }

    public static void ensureInstalled(Context context, Listener listener) throws Exception {
        synchronized (LOCK) {
            if (isInstalled(context)) {
                if (listener != null) listener.onProgress(100, "运行环境已就绪");
                return;
            }
            File hostDir = new File(context.getFilesDir(), "runtime-debs");
            copyAssets(context, hostDir);
            if (listener != null) listener.onProgress(40, "正在准备运行环境");
            UbuntuShell.Result result = UbuntuShell.exec(context, command(), 900, true, line -> {
                if (listener != null && line != null && !line.trim().isEmpty()) {
                    listener.onLog(line);
                }
            });
            if (result.exitCode != 0) {
                throw new IllegalStateException(lastLine(result.output, "运行环境安装失败"));
            }
            if (listener != null) listener.onProgress(100, "运行环境已就绪");
        }
    }

    private static String command() {
        return "set -u\n"
                + "D=" + GUEST_DIR + "\n"
                + "if [ ! -d \"$D\" ]; then echo \"缺少 runtime-debs\"; exit 2; fi\n"
                + "POLICY=/usr/sbin/policy-rc.d\n"
                + "created=0\n"
                + "if [ ! -e \"$POLICY\" ]; then\n"
                + "  printf '#!/bin/sh\\nexit 101\\n' > \"$POLICY\"; chmod 755 \"$POLICY\"; created=1\n"
                + "fi\n"
                + "export DEBIAN_FRONTEND=noninteractive\n"
                + "dpkg -i \"$D\"/*.deb >\"$D/install.log\" 2>&1 || true\n"
                + "dpkg --configure -a >>\"$D/install.log\" 2>&1 || true\n"
                + "if [ \"$created\" = 1 ]; then rm -f \"$POLICY\"; fi\n"
                + "ssh-keygen -A >/dev/null 2>&1 || true\n"
                + "command -v curl >/dev/null 2>&1 || { echo '缺少 curl'; tail -20 \"$D/install.log\"; exit 3; }\n"
                + "if command -v ldd >/dev/null 2>&1 && ldd /usr/bin/curl 2>&1 | grep -q 'not found'; then\n"
                + "  echo 'curl 缺少运行库'; ldd /usr/bin/curl 2>&1 | grep 'not found'; exit 8\n"
                + "fi\n"
                + "command -v adb >/dev/null 2>&1 || { echo '缺少 adb'; tail -20 \"$D/install.log\"; exit 4; }\n"
                + "[ -x /usr/sbin/sshd ] || { echo '缺少 sshd'; tail -20 \"$D/install.log\"; exit 5; }\n"
                + "if command -v ldd >/dev/null 2>&1 && ldd /usr/sbin/sshd 2>&1 | grep -q 'not found'; then\n"
                + "  echo 'sshd 缺少运行库'; ldd /usr/sbin/sshd 2>&1 | grep 'not found'; exit 7\n"
                + "fi\n"
                + "command -v unzip >/dev/null 2>&1 || { echo '缺少 unzip'; tail -20 \"$D/install.log\"; exit 6; }\n"
                + "printf '" + VERSION + "\\n' > /etc/appine-runtime.version\n"
                + "echo 'Appine runtime ready'\n";
    }

    private static void copyAssets(Context context, File target) throws Exception {
        String[] names = context.getAssets().list(ASSET_DIR);
        if (names == null || names.length == 0) {
            throw new IllegalStateException("APK 内缺少 runtime-debs");
        }
        if (!target.exists() && !target.mkdirs()) {
            throw new IllegalStateException("无法创建 runtime-debs 目录");
        }
        byte[] buffer = new byte[64 * 1024];
        for (String name : names) {
            File out = new File(target, name);
            if (out.isFile() && out.length() > 0) continue;
            try (InputStream input = context.getAssets().open(ASSET_DIR + "/" + name);
                 OutputStream output = new FileOutputStream(out)) {
                int read;
                while ((read = input.read(buffer)) >= 0) {
                    output.write(buffer, 0, read);
                }
            }
        }
    }

    private static String lastLine(String text, String fallback) {
        if (text == null) return fallback;
        String[] lines = text.split("\n");
        for (int i = lines.length - 1; i >= 0; i--) {
            String line = lines[i].trim();
            if (!line.isEmpty()) return line;
        }
        return fallback;
    }
}
