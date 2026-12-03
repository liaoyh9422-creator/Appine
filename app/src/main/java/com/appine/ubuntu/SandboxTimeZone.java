package com.appine.ubuntu;

import android.content.Context;
import android.system.Os;
import android.util.Log;

import com.appine.core.TimeZones;
import com.appine.rootfs.UbuntuInstaller;

import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.nio.charset.StandardCharsets;

/**
 * Keeps the Ubuntu rootfs on the device timezone: /etc/timezone plus a
 * /etc/localtime symlink into /usr/share/zoneinfo. Runs are cheap after the
 * first sync; call it when the rootfs becomes available and on activity resume.
 */
public final class SandboxTimeZone {
    private static final String TAG = "SandboxTimeZone";

    private static String lastId;
    private static String lastRoot;

    private SandboxTimeZone() {
    }

    public static synchronized void ensure(Context context) {
        try {
            File rootfs = UbuntuInstaller.rootfsDir(context);
            if (!rootfs.isDirectory()) return;
            String id = TimeZones.deviceId();
            String root = rootfs.getAbsolutePath();
            File localtime = new File(new File(rootfs, "etc"), "localtime");
            if (id.equals(lastId) && root.equals(lastRoot) && exists(localtime)) return;

            String zone = TimeZones.zoneName();
            if (zone == null) {
                // Fixed offset with minutes: the TZ env still gives correct commands.
                lastId = id;
                lastRoot = root;
                return;
            }
            File zoneFile = new File(new File(rootfs, "usr/share/zoneinfo"), zone);
            if (!zoneFile.isFile()) {
                Log.w(TAG, "zoneinfo missing: " + zone);
                lastId = id;
                lastRoot = root;
                return;
            }

            File etc = new File(rootfs, "etc");
            if (!etc.isDirectory() && !etc.mkdirs()) return;
            writeText(new File(etc, "timezone"), zone + "\n");

            String target = "/usr/share/zoneinfo/" + zone;
            if (!isLinkTo(localtime, target) && !link(localtime, target)) {
                copy(zoneFile, localtime);
            }
            lastId = id;
            lastRoot = root;
            Log.i(TAG, "timezone=" + id + " zone=" + zone);
        } catch (Throwable failure) {
            Log.w(TAG, "timezone sync failed", failure);
        }
    }

    /** lstat() keeps a guest-absolute symlink visible even when the host cannot follow it. */
    private static boolean exists(File file) {
        try {
            Os.lstat(file.getAbsolutePath());
            return true;
        } catch (Throwable ignored) {
            return false;
        }
    }

    private static boolean isLinkTo(File file, String target) {
        try {
            return target.equals(Os.readlink(file.getAbsolutePath()));
        } catch (Throwable ignored) {
            return false;
        }
    }

    private static boolean link(File file, String target) {
        File temp = new File(file.getParentFile(), file.getName() + ".appine");
        try {
            temp.delete();
            Os.symlink(target, temp.getAbsolutePath());
            file.delete();
            Os.rename(temp.getAbsolutePath(), file.getAbsolutePath());
            return true;
        } catch (Throwable failure) {
            temp.delete();
            try {
                file.delete();
                Os.symlink(target, file.getAbsolutePath());
                return true;
            } catch (Throwable ignored) {
                return false;
            }
        }
    }

    private static void copy(File source, File target) throws Exception {
        // Never open a symlink for writing: it would overwrite the zoneinfo file.
        target.delete();
        try (FileInputStream input = new FileInputStream(source);
             FileOutputStream output = new FileOutputStream(target)) {
            byte[] buffer = new byte[4096];
            int read;
            while ((read = input.read(buffer)) > 0) output.write(buffer, 0, read);
        }
    }

    private static void writeText(File file, String text) throws Exception {
        File temp = new File(file.getParentFile(), file.getName() + ".appine");
        try (FileOutputStream output = new FileOutputStream(temp)) {
            output.write(text.getBytes(StandardCharsets.UTF_8));
        }
        file.delete();
        if (!temp.renameTo(file)) throw new Exception("rename failed: " + temp);
    }
}
