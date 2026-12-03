package com.appine.storage;

import java.io.File;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

/**
 * Host (Android) and sandbox (Linux PRoot) storage binding, matching TaiXu's model:
 * PRoot receives {@code -b <hostPath>:<guestPath>}.
 */
public final class StorageMountBinding {
    /** Guest mount roots allowed for custom bindings. */
    public static final List<String> ALLOWED_GUEST_MOUNT_ROOTS =
            Arrays.asList("/mnt", "/sdcard");

    /** Host shared storage root allowed for bindings. */
    public static final String SHARED_STORAGE_ROOT = "/storage/emulated/0";

    public final String id;
    public final String name;
    public final String hostPath;
    public final String guestPath;
    public final boolean enabled;
    public final boolean isSystemDefault;

    public StorageMountBinding(String id, String name, String hostPath, String guestPath,
                               boolean enabled, boolean isSystemDefault) {
        this.id = id;
        this.name = name;
        this.hostPath = hostPath;
        this.guestPath = guestPath;
        this.enabled = enabled;
        this.isSystemDefault = isSystemDefault;
    }

    /** Collapse empty segments and "."; reject relative paths and "..". */
    public static String normalizeGuestPath(String path) {
        if (path == null || !path.startsWith("/")) return null;
        List<String> segments = new ArrayList<>();
        for (String segment : path.split("/")) {
            if (segment.isEmpty() || ".".equals(segment)) continue;
            if ("..".equals(segment)) return null;
            segments.add(segment);
        }
        if (segments.isEmpty()) return "/";
        return "/" + String.join("/", segments);
    }

    public static boolean isGuestPathAllowed(String guestPath) {
        String guest = normalizeGuestPath(guestPath);
        if (guest == null) return false;
        for (String root : ALLOWED_GUEST_MOUNT_ROOTS) {
            if (guest.equals(root) || guest.startsWith(root + "/")) return true;
        }
        return false;
    }

    public static boolean isHostPathAllowed(String hostPath) {
        if (hostPath == null || hostPath.trim().isEmpty()) return false;
        try {
            File shared = new File(SHARED_STORAGE_ROOT).getCanonicalFile();
            File host = new File(hostPath).getCanonicalFile();
            return host.equals(shared)
                    || host.getAbsolutePath().startsWith(shared.getAbsolutePath() + File.separator);
        } catch (Throwable ignored) {
            return false;
        }
    }

    /** First human-readable validation error, or null when valid. Mirrors TaiXu's rules. */
    public static String validationError(StorageMountBinding binding) {
        if (binding == null) return "挂载配置为空";
        if (binding.hostPath == null || binding.hostPath.indexOf(':') >= 0
                || binding.hostPath.indexOf('\u0000') >= 0) {
            return "宿主挂载路径包含非法字符";
        }
        if (binding.guestPath == null || binding.guestPath.indexOf(':') >= 0
                || binding.guestPath.indexOf('\u0000') >= 0) {
            return "容器挂载路径包含非法字符";
        }
        if (!binding.guestPath.startsWith("/")) return "容器挂载路径必须是绝对路径";
        if (normalizeGuestPath(binding.guestPath) == null) return "容器挂载路径不允许包含 ..";
        if (!isGuestPathAllowed(binding.guestPath)) return "容器挂载仅允许位于 /mnt 或 /sdcard 内";
        if (!isHostPathAllowed(binding.hostPath)) {
            return "宿主挂载仅允许位于 " + SHARED_STORAGE_ROOT + " 内";
        }
        return null;
    }
}
