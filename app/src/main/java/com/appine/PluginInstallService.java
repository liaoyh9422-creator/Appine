package com.appine;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.Service;
import android.content.Context;
import android.content.Intent;
import android.net.Uri;
import android.os.Build;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;

import com.appine.plugin.PluginManifest;
import com.appine.plugin.PluginProfileWriter;
import com.appine.plugin.PluginStore;

import java.util.Locale;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * Runs plugin installs in a foreground service so extraction, install scripts and verification
 * keep running while the UI is in the background, and the user can follow progress from the
 * notification shade.
 */
public class PluginInstallService extends Service {
    public static final String ACTION_INSTALL = "com.appine.plugin.INSTALL";
    public static final String ACTION_UNINSTALL = "com.appine.plugin.UNINSTALL";
    public static final String EXTRA_URI = "uri";
    public static final String EXTRA_MANIFEST = "manifest";
    public static final String EXTRA_ID = "id";
    public static final String EXTRA_DELETE_DATA = "delete_data";

    private static final String CHANNEL_ID = "plugin_install";
    private static final int NOTIFICATION_ID = 4701;

    /** Polled by PluginCenterActivity; also survives activity recreation. */
    public static volatile boolean running;
    public static volatile boolean finished;
    public static volatile boolean success;
    public static volatile String stateTitle = "";
    public static volatile String stateMessage = "";
    public static volatile String stateLog = "";
    public static volatile String stateError = "";
    public static volatile long startedAt;
    public static volatile int progressPercent;
    public static volatile String operation = "install";

    private final Handler main = new Handler(Looper.getMainLooper());
    private final ExecutorService worker = Executors.newSingleThreadExecutor();
    private final AtomicBoolean started = new AtomicBoolean(false);
    private NotificationManager notifications;
    private long lastNotifyAt;

    public static void resetState() {
        running = false;
        finished = false;
        success = false;
        stateTitle = "";
        stateMessage = "";
        stateLog = "";
        stateError = "";
        progressPercent = 0;
    }

    public static void appendLine(String line) {
        if (line == null) return;
        String text = stateLog;
        if (text.length() > 24000) text = text.substring(text.length() - 12000);
        stateLog = text.isEmpty() ? line : text + "\n" + line;
        String trimmed = line.trim();
        if (trimmed.startsWith("[APPINE_PROGRESS:")) {
            int end = trimmed.indexOf(']');
            if (end > 17) {
                try {
                    progressPercent = Integer.parseInt(trimmed.substring(17, end).trim());
                } catch (Throwable ignored) {
                }
            }
        }
    }

    @Override
    public void onCreate() {
        super.onCreate();
        notifications = (NotificationManager) getSystemService(Context.NOTIFICATION_SERVICE);
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            NotificationChannel channel = new NotificationChannel(CHANNEL_ID, "插件安装",
                    NotificationManager.IMPORTANCE_LOW);
            channel.setDescription("导入和安装 Appine 插件");
            channel.setShowBadge(false);
            notifications.createNotificationChannel(channel);
        }
    }

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        String action = intent == null ? null : intent.getAction();
        if (!ACTION_INSTALL.equals(action) && !ACTION_UNINSTALL.equals(action)) {
            stopSelf();
            return START_NOT_STICKY;
        }
        if (!started.compareAndSet(false, true)) {
            return START_NOT_STICKY;
        }
        if (ACTION_UNINSTALL.equals(action)) {
            String id = intent.getStringExtra(EXTRA_ID);
            if (id == null) {
                stopSelf();
                return START_NOT_STICKY;
            }
            final boolean deleteData = intent.getBooleanExtra(EXTRA_DELETE_DATA, false);
            resetState();
            operation = "uninstall";
            running = true;
            startedAt = System.currentTimeMillis();
            stateTitle = "正在卸载插件";
            stateMessage = deleteData ? "删除程序和数据" : "删除程序，保留数据";
            startForeground(NOTIFICATION_ID, buildNotification(true, 0));
            final String pluginId = id;
            worker.execute(() -> {
                PluginStore store = new PluginStore(this);
                try {
                    com.appine.plugin.InstalledPlugin plugin = store.find(pluginId);
                    if (plugin == null) throw new IllegalStateException("插件未安装");
                    store.uninstall(plugin, deleteData, line -> {
                        appendLine(line);
                        notifyThrottled();
                    });
                    main.post(() -> finish(true, "已卸载"));
                } catch (Throwable failure) {
                    main.post(() -> finish(false, "卸载失败：" + message(failure)));
                }
            });
            return START_NOT_STICKY;
        }

        String uriText = intent.getStringExtra(EXTRA_URI);
        String manifestText = intent.getStringExtra(EXTRA_MANIFEST);
        if (uriText == null || manifestText == null) {
            stopSelf();
            return START_NOT_STICKY;
        }
        resetState();
        operation = "install";
        running = true;
        startedAt = System.currentTimeMillis();
        stateTitle = "正在读取插件";
        stateMessage = "准备安装";
        startForeground(NOTIFICATION_ID, buildNotification(true, 0));

        final PluginManifest manifest;
        try {
            manifest = PluginManifest.parse(manifestText);
        } catch (Throwable failure) {
            finish(false, "插件清单无效：" + message(failure));
            return START_NOT_STICKY;
        }
        final Uri uri = Uri.parse(uriText);
        worker.execute(() -> {
            PluginStore store = new PluginStore(this);
            try {
                store.install(uri, manifest,
                        (bytes, entry) -> {
                            stateMessage = formatBytes(bytes) + " · " + entry;
                            progressPercent = 0;
                            notifyThrottled();
                        },
                        line -> {
                            appendLine(line);
                            notifyThrottled();
                        },
                        () -> false);
                main.post(() -> finish(true, "安装完成"));
            } catch (Throwable failure) {
                main.post(() -> finish(false, "安装失败：" + message(failure)));
            }
        });
        return START_NOT_STICKY;
    }

    private void finish(boolean ok, String message) {
        running = false;
        finished = true;
        success = ok;
        stateTitle = ok
                ? ("uninstall".equals(operation) ? "已卸载" : "安装完成")
                : "插件操作失败";
        stateMessage = message;
        stateError = ok ? "" : message;
        if (ok) PluginProfileWriter.sync(this);
        if (!ok) appendLine(message);
        Notification.Builder builder = notificationBuilder();
        builder.setOngoing(false)
                .setAutoCancel(true)
                .setOnlyAlertOnce(true)
                .setContentTitle(stateTitle)
                .setContentText(message)
                .setStyle(new Notification.BigTextStyle().bigText(message))
                .setProgress(0, 0, false);
        notifications.notify(NOTIFICATION_ID, builder.build());
        stopForeground(STOP_FOREGROUND_DETACH);
        stopSelf();
    }

    private void notifyThrottled() {
        long now = System.currentTimeMillis();
        if (now - lastNotifyAt < 700) return;
        lastNotifyAt = now;
        if (!running) return;
        Notification n = buildNotification(true, progressPercent);
        notifications.notify(NOTIFICATION_ID, n);
    }

    private Notification buildNotification(boolean ongoing, int percent) {
        Notification.Builder builder = notificationBuilder();
        builder.setOngoing(ongoing)
                .setOnlyAlertOnce(true)
                .setContentTitle(stateTitle.isEmpty() ? "正在安装插件" : stateTitle)
                .setContentText(progressText())
                .setStyle(new Notification.BigTextStyle().bigText(progressText()))
                .setProgress(100, percent, percent <= 0);
        return builder.build();
    }

    private String progressText() {
        StringBuilder text = new StringBuilder();
        text.append(stateMessage);
        if (stateLog != null && !stateLog.isEmpty()) {
            String[] lines = stateLog.split("\n");
            String last = "";
            for (int i = lines.length - 1; i >= 0; i--) {
                if (!lines[i].trim().isEmpty()) {
                    last = lines[i].trim();
                    break;
                }
            }
            if (!last.isEmpty() && !text.toString().contains(last)) {
                text.append('\n').append(last);
            }
        }
        long seconds = Math.max(0, (System.currentTimeMillis() - startedAt) / 1000);
        text.append("\n已用时 ").append(seconds / 60).append(':')
                .append(String.format(Locale.ROOT, "%02d", seconds % 60));
        return text.toString();
    }

    private Notification.Builder notificationBuilder() {
        Notification.Builder builder;
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            builder = new Notification.Builder(this, CHANNEL_ID);
        } else {
            builder = new Notification.Builder(this);
        }
        builder.setSmallIcon(android.R.drawable.stat_sys_download)
                .setContentIntent(android.app.PendingIntent.getActivity(this, 0,
                        new Intent(this, PluginCenterActivity.class)
                                .addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP),
                        android.app.PendingIntent.FLAG_UPDATE_CURRENT
                                | (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M
                                ? android.app.PendingIntent.FLAG_IMMUTABLE : 0)));
        return builder;
    }

    private static String formatBytes(long bytes) {
        if (bytes < 1024) return bytes + " B";
        if (bytes < 1024 * 1024) return String.format(Locale.ROOT, "%.1f KB", bytes / 1024.0);
        if (bytes < 1024L * 1024 * 1024) return String.format(Locale.ROOT, "%.1f MB", bytes / 1024.0 / 1024.0);
        return String.format(Locale.ROOT, "%.2f GB", bytes / 1024.0 / 1024.0 / 1024.0);
    }

    private static String message(Throwable failure) {
        if (failure == null) return "未知错误";
        return failure.getMessage() == null ? failure.toString() : failure.getMessage();
    }

    @Override
    public void onDestroy() {
        worker.shutdownNow();
        super.onDestroy();
    }

    @Override
    public IBinder onBind(Intent intent) {
        return null;
    }
}
