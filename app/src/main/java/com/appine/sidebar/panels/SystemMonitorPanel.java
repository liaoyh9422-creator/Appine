package com.appine.sidebar.panels;

import android.content.Context;
import android.content.res.ColorStateList;
import android.graphics.Color;
import android.graphics.Typeface;
import android.os.Debug;
import android.os.Environment;
import android.os.Handler;
import android.os.Looper;
import android.os.Process;
import android.os.SystemClock;
import android.view.View;
import android.view.ViewGroup;
import android.widget.LinearLayout;
import android.widget.ProgressBar;
import android.widget.ScrollView;
import android.widget.TextView;

import com.appine.sidebar.Host;
import com.appine.sidebar.RightSidebar;
import com.appine.ui.UiTheme;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.BufferedReader;
import java.io.File;
import java.io.FileReader;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * System monitor panel. Which metrics appear, their display names, order and
 * refresh interval all come from tabN.json params:
 *
 *   {"panel":"monitor","params":{
 *      "interval": 1000,
 *      "metrics": [
 *        {"id":"pss","name":"应用内存"},
 *        {"id":"cpu","name":"应用 CPU"},
 *        {"id":"storage","name":"存储","bar":true}
 *      ]}}
 *
 * Only metrics Appine can actually read are supported; unknown ids are skipped.
 */
public final class SystemMonitorPanel implements RightSidebar.Panel {

    /** id -> default section name. Order here is the fallback order. */
    private static final Map<String, String> DEFAULT_NAMES = new LinkedHashMap<>();

    static {
        DEFAULT_NAMES.put("pss", "应用内存");
        DEFAULT_NAMES.put("cpu", "应用 CPU");
        DEFAULT_NAMES.put("sysmem", "系统内存");
        DEFAULT_NAMES.put("storage", "存储 /data");
        DEFAULT_NAMES.put("network", "网络（本应用）");
        DEFAULT_NAMES.put("uptime", "运行");
        DEFAULT_NAMES.put("heap", "堆内存");
        DEFAULT_NAMES.put("threads", "线程");
        DEFAULT_NAMES.put("fds", "文件描述符");
        DEFAULT_NAMES.put("sessions", "会话");
    }

    private static final String[] DEFAULT_ORDER = {
            "pss", "cpu", "sysmem", "storage", "network", "uptime"
    };

    private final Context context;
    private final Host host;
    private final Handler main = new Handler(Looper.getMainLooper());
    private final ExecutorService sampler = Executors.newSingleThreadExecutor();
    private final AtomicBoolean sampling = new AtomicBoolean(false);
    private final AtomicBoolean visible = new AtomicBoolean(false);

    private final List<Metric> metrics = new ArrayList<>();
    private final List<Row> rows = new ArrayList<>();
    private long intervalMs = 1000L;

    private long lastCpuTime = -1;
    private long lastCpuWall = -1;
    private long lastRx = -1;
    private long lastTx = -1;
    private long lastNetWall = -1;

    private final Runnable ticker = new Runnable() {
        @Override
        public void run() {
            if (!visible.get()) return;
            sample();
            main.postDelayed(this, intervalMs);
        }
    };

    public SystemMonitorPanel(Context context, Host host, JSONObject params) {
        this.context = context.getApplicationContext();
        this.host = host;
        if (params != null) {
            intervalMs = Math.max(500, Math.min(5000, params.optInt("interval", 1000)));
            parseMetrics(params.optJSONArray("metrics"));
        }
        if (metrics.isEmpty()) {
            for (String id : DEFAULT_ORDER) {
                metrics.add(new Metric(id, DEFAULT_NAMES.get(id), true));
            }
        }
    }

    private void parseMetrics(JSONArray array) {
        if (array == null) return;
        for (int i = 0; i < array.length(); i++) {
            Object item = array.opt(i);
            String id;
            String name = null;
            boolean bar = true;
            if (item instanceof JSONObject) {
                JSONObject object = (JSONObject) item;
                id = object.optString("id", "").trim();
                name = object.optString("name", "").trim();
                bar = object.optBoolean("bar", true);
            } else {
                id = String.valueOf(item).trim();
            }
            if (!DEFAULT_NAMES.containsKey(id)) continue;
            if (name == null || name.isEmpty() || name.length() > 16) {
                name = DEFAULT_NAMES.get(id);
            }
            metrics.add(new Metric(id, name, bar));
        }
    }

    @Override
    public View onCreateView(ViewGroup parent) {
        LinearLayout root = new LinearLayout(context);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setPadding(dp(14), dp(10), dp(14), dp(14));

        for (Metric metric : metrics) {
            addSection(root, metric.name);
            Row row = new Row(metric);
            row.value = addValue(root, "—");
            if (metric.bar && supportsBar(metric.id)) {
                row.bar = addBar(root);
            }
            rows.add(row);
        }

        ScrollView scroll = new ScrollView(context);
        scroll.setFillViewport(true);
        scroll.addView(root, new ViewGroup.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        return scroll;
    }

    @Override
    public void onShow() {
        visible.set(true);
        main.removeCallbacks(ticker);
        main.post(ticker);
    }

    @Override
    public void onHide() {
        visible.set(false);
        main.removeCallbacks(ticker);
    }

    private void sample() {
        if (!sampling.compareAndSet(false, true)) return;
        sampler.execute(() -> {
            try {
                Snapshot snapshot = read();
                main.post(() -> {
                    if (visible.get()) apply(snapshot);
                });
            } finally {
                sampling.set(false);
            }
        });
    }

    private void apply(Snapshot s) {
        for (Row row : rows) {
            switch (row.metric.id) {
                case "pss":
                    row.value.setText(String.format(Locale.US, "PSS %s · 堆 %s / %s",
                            formatBytes(s.pssBytes), formatBytes(s.heapUsed), formatBytes(s.heapMax)));
                    setBar(row, percent(s.heapUsed, s.heapMax));
                    break;
                case "heap":
                    row.value.setText(String.format(Locale.US, "已用 %s / %s",
                            formatBytes(s.heapUsed), formatBytes(s.heapMax)));
                    setBar(row, percent(s.heapUsed, s.heapMax));
                    break;
                case "cpu":
                    row.value.setText(String.format(Locale.US, "%s · %d 线程 · %d fd",
                            s.cpuPercent < 0 ? "—" : s.cpuPercent + "%", s.threads, s.fds));
                    break;
                case "threads":
                    row.value.setText(String.valueOf(s.threads));
                    break;
                case "fds":
                    row.value.setText(String.valueOf(s.fds));
                    break;
                case "sysmem":
                    row.value.setText(String.format(Locale.US, "可用 %s / %s",
                            formatBytes(s.availableMemory), formatBytes(s.totalMemory)));
                    setBar(row, percent(s.totalMemory - s.availableMemory, s.totalMemory));
                    break;
                case "storage":
                    row.value.setText(String.format(Locale.US, "可用 %s / %s",
                            formatBytes(s.storageAvailable), formatBytes(s.storageTotal)));
                    setBar(row, percent(s.storageTotal - s.storageAvailable, s.storageTotal));
                    break;
                case "network":
                    row.value.setText(String.format(Locale.US,
                            "↓ %s/s  ↑ %s/s\n累计 ↓ %s  ↑ %s",
                            formatBytes(s.rxRate), formatBytes(s.txRate),
                            formatBytes(s.totalRx), formatBytes(s.totalTx)));
                    break;
                case "uptime":
                    row.value.setText(String.format(Locale.US, "设备 %s · 进程 %s",
                            formatDuration(s.deviceUptime), formatDuration(s.processUptime)));
                    break;
                case "sessions":
                    row.value.setText(s.sessions < 0 ? "—" : String.valueOf(s.sessions));
                    break;
                default:
                    break;
            }
        }
    }

    private static boolean supportsBar(String id) {
        return "pss".equals(id) || "heap".equals(id)
                || "sysmem".equals(id) || "storage".equals(id);
    }

    private void setBar(Row row, int progress) {
        if (row.bar != null) row.bar.setProgress(progress);
    }

    private Snapshot read() {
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
        long value = used * 1000 / total;
        return (int) Math.max(0, Math.min(1000, value));
    }

    private static String formatBytes(long bytes) {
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

    private void addSection(LinearLayout root, String title) {
        TextView view = new TextView(context);
        view.setText(title);
        view.setTextColor(Color.parseColor(UiTheme.C_DIM));
        view.setTextSize(10f);
        view.setTypeface(Typeface.DEFAULT_BOLD);
        LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        params.topMargin = dp(root.getChildCount() == 0 ? 0 : 12);
        root.addView(view, params);
    }

    private TextView addValue(LinearLayout root, String text) {
        TextView view = new TextView(context);
        view.setText(text);
        view.setTextColor(Color.parseColor(UiTheme.C_TEXT));
        view.setTextSize(12f);
        view.setLineSpacing(dp(2), 1f);
        LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        params.topMargin = dp(3);
        root.addView(view, params);
        return view;
    }

    private ProgressBar addBar(LinearLayout root) {
        ProgressBar bar = new ProgressBar(context, null, android.R.attr.progressBarStyleHorizontal);
        bar.setMax(1000);
        bar.setProgressTintList(ColorStateList.valueOf(Color.parseColor(UiTheme.C_BLUE)));
        bar.setProgressBackgroundTintList(ColorStateList.valueOf(Color.parseColor(UiTheme.C_BORDER)));
        LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, dp(5));
        params.topMargin = dp(5);
        root.addView(bar, params);
        return bar;
    }

    private int dp(int value) {
        return UiTheme.dp(context, value);
    }

    private static final class Metric {
        final String id;
        final String name;
        final boolean bar;

        Metric(String id, String name, boolean bar) {
            this.id = id;
            this.name = name;
            this.bar = bar;
        }
    }

    private static final class Row {
        final Metric metric;
        TextView value;
        ProgressBar bar;

        Row(Metric metric) {
            this.metric = metric;
        }
    }

    private static final class Snapshot {
        long pssBytes;
        long heapUsed;
        long heapMax;
        int cpuPercent = -1;
        int threads;
        int fds;
        long totalMemory;
        long availableMemory;
        long storageTotal;
        long storageAvailable;
        long rxRate;
        long txRate;
        long totalRx;
        long totalTx;
        long deviceUptime;
        long processUptime;
        int sessions = -1;
    }
}
