package com.appine.zakoai;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.Intent;
import android.content.pm.ServiceInfo;
import android.os.Build;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;
import android.util.Log;

import androidx.core.app.NotificationCompat;

import com.appine.R;
import com.appine.ZakoaiActivity;
import com.appine.core.PRootConfig;
import com.appine.core.PRootEngine;
import com.appine.core.PRootProcess;
import com.appine.rootfs.UbuntuInstaller;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * Foreground owner for the bundled zakoai-proxy process. The process itself runs inside
 * Appine's existing PRoot Ubuntu rootfs, with Appine's private files mounted at /app.
 */
public class ZakoaiService extends Service {
    public static final String ACTION_START = "com.appine.zakoai.START";
    public static final String ACTION_STOP = "com.appine.zakoai.STOP";

    private static final String TAG = "ZakoaiService";
    private static final String CHANNEL_ID = "zakoai_proxy";
    private static final int NOTIFICATION_ID = 1201;
    private static final int MAX_LOG = 24_000;

    public interface Listener {
        void onZakoaiChanged();
    }

    public class LocalBinder extends android.os.Binder {
        public ZakoaiService getService() {
            return ZakoaiService.this;
        }
    }

    private final LocalBinder binder = new LocalBinder();
    private final Handler main = new Handler(Looper.getMainLooper());
    private final ExecutorService executor = Executors.newSingleThreadExecutor();
    private final StringBuilder log = new StringBuilder();

    private volatile String status = "未启动";
    private volatile boolean running;
    private volatile boolean preparing;
    private volatile boolean failed;
    private volatile boolean cancelled;
    private volatile boolean foreground;
    private volatile String notifiedStatus;
    private volatile PRootProcess process;
    private PRootEngine engine;
    private Listener listener;

    @Override
    public void onCreate() {
        super.onCreate();
        createNotificationChannel();
    }

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        String action = intent == null ? null : intent.getAction();
        if (ACTION_STOP.equals(action)) {
            stopProxy();
            foreground = false;
            stopForeground(true);
            stopSelf();
            return START_NOT_STICKY;
        }
        if (ACTION_START.equals(action)) {
            ensureForeground();
            startProxy();
        }
        return START_NOT_STICKY;
    }

    @Override
    public IBinder onBind(Intent intent) {
        return binder;
    }

    @Override
    public void onDestroy() {
        stopProxy();
        executor.shutdownNow();
        foreground = false;
        stopForeground(true);
        super.onDestroy();
    }

    public void setListener(Listener listener) {
        this.listener = listener;
        notifyChanged();
    }

    public String getStatus() {
        return status;
    }

    public String getLog() {
        synchronized (log) {
            return log.toString();
        }
    }

    public boolean isRunning() {
        return running;
    }

    public boolean isPreparing() {
        return preparing;
    }

    public boolean isFailed() {
        return failed;
    }

    public void startProxy() {
        if (running || preparing) return;
        cancelled = false;
        failed = false;
        preparing = true;
        status = "准备运行环境...";
        appendLog("[zakoai] 准备运行环境");
        notifyChanged();

        executor.execute(() -> {
            try {
                if (!UbuntuInstaller.isInstalled(this)) {
                    status = "正在安装 Ubuntu...";
                    notifyChanged();
                    UbuntuInstaller.install(this, (percent, message) -> {
                        if (cancelled) return;
                        status = "安装 Ubuntu " + percent + "%"
                                + (message == null || message.isEmpty() ? "" : " · " + message);
                        notifyChanged();
                    });
                }
                if (cancelled) {
                    finishCancelled();
                    return;
                }

                status = "释放 zakoai 资源...";
                notifyChanged();
                ZakoaiAssets.ensureExtracted(this);
                if (cancelled) {
                    finishCancelled();
                    return;
                }

                status = "初始化 PRoot...";
                notifyChanged();
                engine = new PRootEngine(this);
                if (!engine.initialize()) {
                    throw new IllegalStateException("PRoot 初始化失败：Ubuntu RootFS 尚未安装");
                }
                if (cancelled) {
                    finishCancelled();
                    return;
                }

                PRootConfig config = new PRootConfig.Builder()
                        .setWorkDir("/app/zakoai/data")
                        .setFakeRoot(true)
                        .setKillOnExit(false)
                        .setExecutable("/app/zakoai/runtime/zakoai-proxy")
                        .addEnv("DATA_DIR", "/app/zakoai/data")
                        .addEnv("WEB_DIR", "/app/zakoai/runtime/web/dist")
                        .addEnv("BIND_ADDR", "127.0.0.1:1990")
                        .addEnv("RUST_LOG", "zakoai_proxy=info")
                        .build();

                status = "启动 zakoai-proxy...";
                notifyChanged();
                PRootProcess started = engine.launch(config);
                process = started;
                running = true;
                preparing = false;
                failed = false;
                status = "运行中 · PID " + started.getPid() + " · http://127.0.0.1:1990/";
                appendLog("[zakoai] started PID " + started.getPid());
                notifyChanged();

                pump(started.getInputStream(), "stdout");
                pump(started.getErrorStream(), "stderr");

                int exit = started.waitFor();
                if (process == started) process = null;
                running = false;
                preparing = false;
                failed = !cancelled && exit != 0;
                status = cancelled ? "已停止"
                        : (failed ? "已退出 · exit " : "已停止 · exit ") + exit;
                appendLog("[zakoai] exited with " + exit);
                notifyChanged();
            } catch (Throwable failure) {
                running = false;
                preparing = false;
                failed = true;
                String message = failure.getMessage() == null ? failure.toString() : failure.getMessage();
                status = "启动失败: " + message;
                appendLog("[zakoai] ERROR " + message);
                Log.e(TAG, "zakoai start failed", failure);
                notifyChanged();
            }
        });
    }

    public void stopProxy() {
        cancelled = true;
        PRootProcess current = process;
        process = null;
        if (current != null) {
            try {
                current.destroyProcessTree();
            } catch (Throwable failure) {
                Log.w(TAG, "Unable to stop zakoai process tree", failure);
            }
        }
        boolean wasActive = running || preparing;
        running = false;
        preparing = false;
        if (wasActive) {
            status = "已停止";
            appendLog("[zakoai] stopped");
            notifyChanged();
        }
    }

    private void finishCancelled() {
        running = false;
        preparing = false;
        status = "已停止";
        appendLog("[zakoai] stopped");
        notifyChanged();
    }

    private void pump(InputStream input, String name) {
        Thread thread = new Thread(() -> {
            try (BufferedReader reader = new BufferedReader(
                    new InputStreamReader(input, StandardCharsets.UTF_8))) {
                String line;
                while ((line = reader.readLine()) != null) {
                    appendLog("[" + name + "] " + line);
                    notifyChanged();
                }
            } catch (IOException ignored) {
            }
        }, "zakoai-" + name);
        thread.setDaemon(true);
        thread.start();
    }

    private void appendLog(String line) {
        synchronized (log) {
            log.append(line).append('\n');
            if (log.length() > MAX_LOG) {
                log.delete(0, log.length() - MAX_LOG);
            }
        }
    }

    private void notifyChanged() {
        Listener current = listener;
        if (current != null) {
            main.post(() -> {
                Listener active = listener;
                if (active != null) active.onZakoaiChanged();
            });
        }
        updateNotification();
    }

    private void ensureForeground() {
        foreground = true;
        notifiedStatus = status;
        Notification notification = buildNotification(status);
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            startForeground(NOTIFICATION_ID, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE);
        } else {
            startForeground(NOTIFICATION_ID, notification);
        }
    }

    private void updateNotification() {
        if (!foreground) return;
        String text = status;
        if (text.equals(notifiedStatus)) return;
        notifiedStatus = text;
        NotificationManager manager = (NotificationManager) getSystemService(NOTIFICATION_SERVICE);
        if (manager != null) manager.notify(NOTIFICATION_ID, buildNotification(text));
    }

    private Notification buildNotification(String text) {
        Intent openIntent = new Intent(this, ZakoaiActivity.class)
                .addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP | Intent.FLAG_ACTIVITY_SINGLE_TOP);
        PendingIntent openPending = PendingIntent.getActivity(
                this, 0, openIntent, pendingIntentFlags());
        Intent stopIntent = new Intent(this, ZakoaiService.class).setAction(ACTION_STOP);
        PendingIntent stopPending = PendingIntent.getService(
                this, 1, stopIntent, pendingIntentFlags());
        return new NotificationCompat.Builder(this, CHANNEL_ID)
                .setSmallIcon(R.drawable.ic_stat_terminal)
                .setContentTitle(getString(R.string.zakoai_notification_title))
                .setContentText(text == null ? "" : text)
                .setStyle(new NotificationCompat.BigTextStyle().bigText(text == null ? "" : text))
                .setOngoing(running || preparing)
                .setOnlyAlertOnce(true)
                .setContentIntent(openPending)
                .addAction(0, getString(R.string.zakoai_notification_stop), stopPending)
                .build();
    }

    private void createNotificationChannel() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return;
        NotificationManager manager = (NotificationManager) getSystemService(NOTIFICATION_SERVICE);
        if (manager == null) return;
        NotificationChannel channel = new NotificationChannel(
                CHANNEL_ID,
                getString(R.string.zakoai_notification_channel),
                NotificationManager.IMPORTANCE_LOW);
        channel.setDescription(getString(R.string.zakoai_notification_channel));
        manager.createNotificationChannel(channel);
    }

    private static int pendingIntentFlags() {
        int flags = PendingIntent.FLAG_UPDATE_CURRENT;
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) flags |= PendingIntent.FLAG_IMMUTABLE;
        return flags;
    }
}
