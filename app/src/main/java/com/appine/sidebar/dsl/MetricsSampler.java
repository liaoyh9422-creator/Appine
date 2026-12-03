package com.appine.sidebar.dsl;

import android.content.Context;
import android.os.Debug;
import android.os.Environment;
import android.os.Process;
import android.os.SystemClock;

import com.appine.sidebar.Host;

import java.io.BufferedReader;
import java.io.File;
import java.io.FileReader;
import java.util.Locale;

/**
 * Samples the metrics exposed to the UI DSL. Only values Appine can actually
 * read are provided; /proc/stat and friends are blocked by SELinux.
 */
public final class MetricsSampler {

    private long lastCpuTime = -1;
    private long lastCpuWall = -1;
    private long lastRx = -1;
    private long lastTx = -1;
    private long lastNetWall = -1;

    public Snapshot sample(Context context, Host host, Snapshot previous) {
        Snapshot s = new Snapshot();
        readMemInfo(s);
        readApp(s);
        readStorage(s);
        readNetwork(s);
        s.deviceUptime = SystemClock.elapsedRealtime();
        s.processUptime = s.deviceUptime - Process.getStartElapsedRealtime();
        s.sessions = host == null ? -1 : host.sessionCount();
        return s;
    }

    public static final class Snapshot {
        public long pssBytes;
        public long heapUsed;
        public long heapMax;
        public int cpuPercent = -1;
        public int threads;
        public int fds;
        public long totalMemory;
        public long availableMemory;
        public long storageTotal;
        public long storageAvailable;
        public long rxRate;
        public long txRate;
        public long totalRx;
        public long totalTx;
        public long deviceUptime;
        public long processUptime;
        public int sessions = -1;
    }

    /** Formatted value for {{metric:id}}. */
    public static String text(String id, Snapshot s) {
        if (s == null) return "—";
        switch (id) {
            case "pss":
                return formatBytes(s.pssBytes);
            case "heap":
                return formatBytes(s.heapUsed) + " / " + formatBytes(s.heapMax);
            case "heap_used":
                return percent(s.heapUsed, s.heapMax) + "%";
            case "cpu":
                return s.cpuPercent < 0 ? "—" : s.cpuPercent + "%";
            case "threads":
                return String.valueOf(s.threads);
            case "fds":
                return String.valueOf(s.fds);
            case "sysmem":
                return formatBytes(s.availableMemory) + " / " + formatBytes(s.totalMemory);
            case "sysmem_used":
                return percent(s.totalMemory - s.availableMemory, s.totalMemory) + "%";
            case "storage":
                return formatBytes(s.storageAvailable) + " / " + formatBytes(s.storageTotal);
            case "storage_used":
                return percent(s.storageTotal - s.storageAvailable, s.storageTotal) + "%";
            case "network":
                return "↓ " + formatBytes(s.rxRate) + "/s  ↑ " + formatBytes(s.txRate) + "/s";
            case "uptime":
                return formatDuration(s.deviceUptime) + " / " + formatDuration(s.processUptime);
            case "sessions":
                return s.sessions < 0 ? "—" : String.valueOf(s.sessions);
            default:
                return "—";
        }
    }

    /** Numeric value for progress bars; NaN when the id has no number. */
    public static double number(String id, Snapshot s) {
        if (s == null) return Double.NaN;
        switch (id) {
            case "cpu":
                return s.cpuPercent < 0 ? Double.NaN : s.cpuPercent;
            case "heap_used":
                return percent(s.heapUsed, s.heapMax);
            case "sysmem_used":
                return percent(s.totalMemory - s.availableMemory, s.totalMemory);
            case "storage_used":
                return percent(s.storageTotal - s.storageAvailable, s.storageTotal);
            case "threads":
                return s.threads;
            case "fds":
                return s.fds;
            case "sessions":
                return s.sessions < 0 ? Double.NaN : s.sessions;
            default:
                return Double.NaN;
        }
    }

    private void readMemInfo(Snapshot s) {
        try (BufferedReader reader = new BufferedReader(new FileReader("/proc/meminfo"))) {
            String line;
            while ((line = reader.readLine()) != null) {
                if (line.startsWith("MemTotal:")) {
                    s.totalMemory = parseKb(line);
                } else if (line.startsWith("MemAvailable:")) {
                    s.availableMemory = parseKb(line);
                }
                if (s.totalMemory > 0 && s.availableMemory > 0) break;
            }
        } catch (Throwable ignored) {
        }
    }

    private void readApp(Snapshot s) {
        try {
            Debug.MemoryInfo info = new Debug.MemoryInfo();
            Debug.getMemoryInfo(info);
            s.pssBytes = info.getTotalPss() * 1024L;
        } catch (Throwable ignored) {
        }
        Runtime runtime = Runtime.getRuntime();
        s.heapUsed = runtime.totalMemory() - runtime.freeMemory();
        s.heapMax = runtime.maxMemory();
        s.threads = readStatusInt("Threads", Thread.activeCount());
        s.fds = countFds();

        long cpu = Process.getElapsedCpuTime();
        long wall = SystemClock.elapsedRealtime();
        if (lastCpuTime >= 0 && wall > lastCpuWall) {
            long cpuDelta = Math.max(0, cpu - lastCpuTime);
            long wallDelta = Math.max(1, wall - lastCpuWall);
            s.cpuPercent = (int) Math.round(cpuDelta * 100.0 / wallDelta);
        }
        lastCpuTime = cpu;
        lastCpuWall = wall;
    }

    private void readStorage(Snapshot s) {
        try {
            android.os.StatFs stat = new android.os.StatFs(
                    Environment.getDataDirectory().getAbsolutePath());
            s.storageTotal = stat.getTotalBytes();
            s.storageAvailable = stat.getAvailableBytes();
        } catch (Throwable ignored) {
        }
    }

    private void readNetwork(Snapshot s) {
        long rx = android.net.TrafficStats.getTotalRxBytes();
        long tx = android.net.TrafficStats.getTotalTxBytes();
        long wall = SystemClock.elapsedRealtime();
        if (lastRx >= 0 && lastTx >= 0 && wall > lastNetWall) {
            long seconds = Math.max(1, (wall - lastNetWall) / 1000);
            s.rxRate = Math.max(0, rx - lastRx) / seconds;
            s.txRate = Math.max(0, tx - lastTx) / seconds;
        }
        lastRx = rx;
        lastTx = tx;
        lastNetWall = wall;
        s.totalRx = rx;
        s.totalTx = tx;
    }

    private static long parseKb(String line) {
        String[] parts = line.split("\\s+");
        for (int i = 1; i < parts.length; i++) {
            if (parts[i].matches("\\d+")) return Long.parseLong(parts[i]) * 1024L;
        }
        return 0L;
    }

    private static int readStatusInt(String key, int fallback) {
        try (BufferedReader reader = new BufferedReader(new FileReader("/proc/self/status"))) {
            String line;
            while ((line = reader.readLine()) != null) {
                if (!line.startsWith(key + ":")) continue;
                String[] parts = line.split("\\s+");
                if (parts.length >= 2) return Integer.parseInt(parts[1]);
            }
        } catch (Throwable ignored) {
        }
        return fallback;
    }

    private static int countFds() {
        String[] entries = new File("/proc/self/fd").list();
        return entries == null ? 0 : entries.length;
    }

    private static int percent(long used, long total) {
        if (total <= 0) return 0;
        return (int) Math.max(0, Math.min(100, Math.round(used * 100.0 / total)));
    }

    public static String formatBytes(long bytes) {
        if (bytes <= 0) return "0 B";
        double value = bytes;
        String[] units = {"B", "KB", "MB", "GB", "TB"};
        int unit = 0;
        while (value >= 1024 && unit < units.length - 1) {
            value /= 1024;
            unit++;
        }
        if (unit == 0) return String.format(Locale.US, "%.0f %s", value, units[unit]);
        return String.format(Locale.US, "%.1f %s", value, units[unit]);
    }

    private static String formatDuration(long millis) {
        long seconds = millis / 1000;
        long days = seconds / 86400;
        long hours = (seconds % 86400) / 3600;
        long minutes = (seconds % 3600) / 60;
        if (days > 0) return String.format(Locale.US, "%dd%02dh", days, hours);
        if (hours > 0) return String.format(Locale.US, "%dh%02dm", hours, minutes);
        return String.format(Locale.US, "%dm%02ds", minutes, seconds % 60);
    }
}
