package com.appine.terminal;

import android.content.Context;
import android.content.pm.PackageInfo;
import android.util.Log;

import com.appine.rootfs.UbuntuInstaller;

import java.io.BufferedReader;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;

/**
 * Writes the small shell welcome script that is printed before an Appine terminal
 * becomes interactive. It lives in the Ubuntu rootfs and is intentionally local-only:
 * SSH sessions do not source it.
 *
 * Two variants: a one-time note after the first shell start, then a three-line
 * reminder. Both are plain text, no boxes, so CJK width never needs padding math.
 */
public final class AppineWelcome {
    private static final String TAG = "AppineWelcome";
    private static final String RELATIVE_PATH = "etc/appine-welcome";
    private static final String SEEN_MARKER = "etc/appine-welcome.seen";

    private AppineWelcome() {
    }

    public static void ensureInstalled(Context context) {
        try {
            File rootfs = UbuntuInstaller.rootfsDir(context);
            File etc = new File(rootfs, "etc");
            if (!etc.isDirectory() && !etc.mkdirs()) return;
            File target = new File(rootfs, RELATIVE_PATH);
            File temp = new File(etc, ".appine-welcome.tmp");
            boolean firstRun = !new File(rootfs, SEEN_MARKER).exists();
            String script = script(versionName(context), osName(rootfs), firstRun);
            try (FileOutputStream output = new FileOutputStream(temp)) {
                output.write(script.getBytes(StandardCharsets.UTF_8));
                output.getFD().sync();
            }
            temp.setReadable(true, false);
            temp.setWritable(false, false);
            temp.setExecutable(false, false);
            if (target.exists() && !target.delete()) return;
            if (!temp.renameTo(target)) return;
            target.setReadable(true, false);
            target.setWritable(false, false);
            target.setExecutable(false, false);
        } catch (Throwable failure) {
            Log.w(TAG, "Unable to write terminal welcome", failure);
        }
    }

    private static String script(String version, String os, boolean firstRun) {
        StringBuilder script = new StringBuilder(640);
        script.append("#!/bin/sh\n");
        script.append("printf '\\033[38;5;213m%s\\033[0m\\n' 'Appine ")
                .append(shellQuote(version)).append(" · ").append(shellQuote(os)).append("'\n");
        if (firstRun) {
            script.append("printf '\\n'\n");
            script.append("printf '%s\\n' '安装完成，可以开始了'\n");
            script.append("printf '\\n'\n");
            script.append("printf '%s\\n' '1  apt update'\n");
            script.append("printf '%s\\n' '2  更多 → SSH 服务端'\n");
            script.append("printf '%s\\n' '3  更多 → 存储挂载'\n");
            script.append("printf '\\n'\n");
            script.append(": > /").append(SEEN_MARKER).append(" 2>/dev/null\n");
        } else {
            script.append("printf '%s\\n' 'apt update && apt install <pkg>'\n");
            script.append("printf '\\033[38;5;245m%s\\033[0m\\n' '更多 → 存储挂载 / SSH / Zakoai'\n");
            script.append("printf '\\n'\n");
        }
        return script.toString();
    }

    private static String versionName(Context context) {
        try {
            PackageInfo info = context.getPackageManager()
                    .getPackageInfo(context.getPackageName(), 0);
            return info.versionName == null ? "1.0" : info.versionName;
        } catch (Throwable ignored) {
            return "1.0";
        }
    }

    /** Reads PRETTY_NAME from the rootfs /etc/os-release, e.g. "Ubuntu 24.04.5 LTS". */
    private static String osName(File rootfs) {
        File osRelease = new File(rootfs, "etc/os-release");
        if (!osRelease.isFile()) return "Ubuntu";
        try (BufferedReader reader = new BufferedReader(
                new InputStreamReader(new FileInputStream(osRelease), StandardCharsets.UTF_8))) {
            String line;
            while ((line = reader.readLine()) != null) {
                if (!line.startsWith("PRETTY_NAME=")) continue;
                String value = line.substring("PRETTY_NAME=".length()).trim();
                if (value.length() >= 2 && value.startsWith("\"") && value.endsWith("\"")) {
                    value = value.substring(1, value.length() - 1);
                }
                return value.isEmpty() ? "Ubuntu" : value;
            }
        } catch (Throwable ignored) {
        }
        return "Ubuntu";
    }

    private static String shellQuote(String value) {
        return value.replace("'", "'\\''");
    }
}
