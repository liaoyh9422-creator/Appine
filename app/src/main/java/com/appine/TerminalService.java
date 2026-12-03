package com.appine;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.Intent;
import android.os.Binder;
import android.os.Build;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;
import android.util.Log;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import com.appine.core.PRootConfig;
import com.appine.core.PRootEngine;
import com.appine.device.DeviceAccess;
import com.appine.device.DeviceAccessServer;
import com.appine.rootfs.RuntimePackInstaller;
import com.appine.rootfs.UbuntuInstaller;
import com.appine.environment.EnvironmentVariableResolver;
import com.appine.plugin.PluginEnvironmentResolver;
import com.appine.ssh.client.SshClientManager;
import com.appine.ssh.client.SshRemoteSession;
import com.appine.ssh.client.SshTerminalBackend;
import com.appine.plugin.PluginProfileWriter;
import com.appine.ssh.server.SshServerManager;
import com.appine.storage.StorageMountResolver;
import com.appine.terminal.AppineWelcome;
import com.appine.terminal.TerminalProfile;
import com.termux.terminal.TerminalSession;
import com.termux.terminal.TerminalSessionClient;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * Owns the PRoot engine and every terminal session. The Activity only binds to this
 * service and renders one session at a time, so rotating the screen or leaving the app
 * does not kill the shell.
 */
public class TerminalService extends Service {
    public static final String ACTION_STOP = "com.appine.action.STOP";
    public static final String ACTION_NEW_SESSION = "com.appine.action.NEW_SESSION";
    public static final String EXTRA_SESSION_LABEL = "com.appine.extra.SESSION_LABEL";
    public static final String EXTRA_SESSION_WORKDIR = "com.appine.extra.SESSION_WORKDIR";
    public static final String ACTION_OPEN_REMOTE_SESSION = "com.appine.action.OPEN_REMOTE_SESSION";
    public static final String EXTRA_REMOTE_SERVER_ID = "com.appine.extra.REMOTE_SERVER_ID";
    public static final String EXTRA_REMOTE_SESSION_LABEL = "com.appine.extra.REMOTE_SESSION_LABEL";

    private static final String TAG = "TerminalService";
    private static final String CHANNEL_ID = "appine_terminal";
    private static final int NOTIFICATION_ID = 1101;

    private SshServerManager.Listener sshListener;

    public interface Listener {
        void onSessionsChanged();
        void onEngineStatus(String message, boolean error);
        void onInstallProgress(int percent, String message);

        default void onInstallLog(String line) {
        }

        default void onInstallBytes(long done, long total, long bytesPerSecond) {
        }
    }

    public interface SessionCallback {
        void onCreated(SessionRecord record);
        void onError(String message);
    }

    public static final class SessionRecord {
        public final String id;
        public volatile String label;
        public final long createdAt;
        public final TerminalSession session;
        public volatile String title = "";
        public volatile int exitStatus = -1;

        SessionRecord(String id, String label, TerminalSession session) {
            this.id = id;
            this.label = label;
            this.createdAt = System.currentTimeMillis();
            this.session = session;
        }

        public boolean isRunning() {
            return session != null && session.isRunning();
        }
    }

    public class LocalBinder extends Binder {
        public TerminalService getService() {
            return TerminalService.this;
        }
    }

    private final LocalBinder binder = new LocalBinder();
    private final Handler main = new Handler(Looper.getMainLooper());
    private final ExecutorService executor = Executors.newSingleThreadExecutor();
    private final List<SessionRecord> sessions = new ArrayList<>();

    private volatile PRootEngine engine;
    private volatile boolean engineReady;
    private volatile boolean creating;
    private volatile boolean installing;
    private volatile int installPercent;
    private final AtomicBoolean installCancelled = new AtomicBoolean(false);
    private int nextSessionNumber = 1;
    private Listener listener;
    private volatile TerminalSessionClient activityClient;

    private final TerminalSessionClient serviceClient = new TerminalSessionClient() {
        @Override
        public void onTextChanged(@NonNull TerminalSession changedSession) {
            TerminalSessionClient client = activityClient;
            if (client != null) client.onTextChanged(changedSession);
        }

        @Override
        public void onTitleChanged(@NonNull TerminalSession changedSession) {
            SessionRecord record = find(changedSession);
            if (record != null) {
                String title = changedSession.getTitle();
                record.title = title == null ? "" : title;
            }
            TerminalSessionClient client = activityClient;
            if (client != null) client.onTitleChanged(changedSession);
            notifySessions();
        }

        @Override
        public void onSessionFinished(@NonNull TerminalSession finishedSession) {
            SessionRecord record = find(finishedSession);
            if (record != null) {
                record.exitStatus = finishedSession.getExitStatus();
                synchronized (sessions) {
                    sessions.remove(record);
                }
            }
            TerminalSessionClient client = activityClient;
            if (client != null) client.onSessionFinished(finishedSession);
            notifySessions();
        }

        @Override
        public void onCopyTextToClipboard(@NonNull TerminalSession session, String text) {
            TerminalSessionClient client = activityClient;
            if (client != null) client.onCopyTextToClipboard(session, text);
        }

        @Override
        public void onPasteTextFromClipboard(@Nullable TerminalSession session) {
            TerminalSessionClient client = activityClient;
            if (client != null) client.onPasteTextFromClipboard(session);
        }

        @Override
        public void onBell(@NonNull TerminalSession session) {
            TerminalSessionClient client = activityClient;
            if (client != null) client.onBell(session);
        }

        @Override
        public void onColorsChanged(@NonNull TerminalSession session) {
            TerminalSessionClient client = activityClient;
            if (client != null) client.onColorsChanged(session);
        }

        @Override
        public void onTerminalCursorStateChange(boolean state) {
            TerminalSessionClient client = activityClient;
            if (client != null) client.onTerminalCursorStateChange(state);
        }

        @Override
        public Integer getTerminalCursorStyle() {
            TerminalSessionClient client = activityClient;
            return client == null ? null : client.getTerminalCursorStyle();
        }

        @Override
        public void logError(String tag, String message) {
            TerminalSessionClient client = activityClient;
            if (client != null) client.logError(tag, message); else Log.e(tag, message);
        }

        @Override
        public void logWarn(String tag, String message) {
            TerminalSessionClient client = activityClient;
            if (client != null) client.logWarn(tag, message); else Log.w(tag, message);
        }

        @Override
        public void logInfo(String tag, String message) {
            TerminalSessionClient client = activityClient;
            if (client != null) client.logInfo(tag, message); else Log.i(tag, message);
        }

        @Override
        public void logDebug(String tag, String message) {
            TerminalSessionClient client = activityClient;
            if (client != null) client.logDebug(tag, message); else Log.d(tag, message);
        }

        @Override
        public void logVerbose(String tag, String message) {
            TerminalSessionClient client = activityClient;
            if (client != null) client.logVerbose(tag, message); else Log.v(tag, message);
        }

        @Override
        public void logStackTraceWithMessage(String tag, String message, Exception e) {
            TerminalSessionClient client = activityClient;
            if (client != null) client.logStackTraceWithMessage(tag, message, e);
            else Log.e(tag, message, e);
        }

        @Override
        public void logStackTrace(String tag, Exception e) {
            TerminalSessionClient client = activityClient;
            if (client != null) client.logStackTrace(tag, e);
            else Log.e(tag, "TerminalSession trace", e);
        }
    };

    @Override
    public void onCreate() {
        super.onCreate();
        createNotificationChannel();
        startForeground(NOTIFICATION_ID, buildNotification());
        DeviceAccess.init(this);
        DeviceAccessServer.start(this);
        SshServerManager.get(this).onServiceStarted();
        PluginProfileWriter.sync(this);
        new com.appine.plugin.PluginStore(this).pruneInactiveVersions();
        sshListener = state -> main.post(this::updateNotification);
        SshServerManager.get(this).addListener(sshListener);
    }

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        String action = intent == null ? null : intent.getAction();
        if (ACTION_STOP.equals(action)) {
            SshServerManager.get(this).onServiceStopped();
            closeAllSessions();
            stopForeground(true);
            stopSelf();
            return START_NOT_STICKY;
        }
        if (ACTION_NEW_SESSION.equals(action)) {
            createSession(intent == null ? null : intent.getStringExtra(EXTRA_SESSION_LABEL),
                    intent == null ? null : intent.getStringExtra(EXTRA_SESSION_WORKDIR), null);
            return START_NOT_STICKY;
        }
        if (ACTION_OPEN_REMOTE_SESSION.equals(action)) {
            createRemoteSession(intent == null ? null : intent.getStringExtra(EXTRA_REMOTE_SERVER_ID),
                    intent == null ? null : intent.getStringExtra(EXTRA_REMOTE_SESSION_LABEL));
            return START_NOT_STICKY;
        }
        return START_NOT_STICKY;
    }

    @Override
    public IBinder onBind(Intent intent) {
        return binder;
    }

    @Override
    public boolean onUnbind(Intent intent) {
        activityClient = null;
        listener = null;
        return false;
    }

    @Override
    public void onDestroy() {
        if (sshListener != null) {
            SshServerManager.get(this).removeListener(sshListener);
            sshListener = null;
        }
        SshServerManager.get(this).onServiceStopped();
        DeviceAccessServer.stop();
        closeAllSessionsInternal();
        executor.shutdownNow();
        stopForeground(true);
        super.onDestroy();
    }

    public void setListener(Listener listener) {
        this.listener = listener;
    }

    public void setActivityClient(TerminalSessionClient client) {
        this.activityClient = client;
    }

    public List<SessionRecord> getSessions() {
        synchronized (sessions) {
            return new ArrayList<>(sessions);
        }
    }

    public boolean isEngineReady() {
        return engineReady;
    }

    public boolean isCreating() {
        return creating;
    }

    public void cancelInstallation() {
        installCancelled.set(true);
        notifyInstallProgress(installPercent, "正在取消…");
    }

    public void createSession(String requestedLabel, SessionCallback callback) {
        createSession(requestedLabel, null, callback);
    }

    public void createSession(String requestedLabel, String requestedWorkDir, SessionCallback callback) {
        synchronized (this) {
            if (creating) {
                if (callback != null) callback.onError("A session is already starting");
                return;
            }
            creating = true;
        }
        // If the user stopped the last session, re-enter foreground when a new one starts.
        try {
            startForeground(NOTIFICATION_ID, buildNotification());
        } catch (Throwable failure) {
            Log.w(TAG, "Unable to enter foreground", failure);
        }
        notifyEngineStatus("Starting Linux...", false);
        executor.execute(() -> {
            try {
                installCancelled.set(false);
                boolean ubuntuInstalled = UbuntuInstaller.isInstalled(TerminalService.this);
                if (!ubuntuInstalled) {
                    installing = true;
                    installPercent = 0;
                    notifyInstallProgress(0, "准备中");
                    UbuntuInstaller.install(TerminalService.this, new UbuntuInstaller.Listener() {
                        @Override
                        public void onProgress(int percent, String message) {
                            installPercent = Math.min(90, percent * 90 / 100);
                            notifyInstallProgress(installPercent, message);
                        }

                        @Override
                        public void onLog(String line) {
                            notifyInstallLog(line);
                        }

                        @Override
                        public void onBytes(long done, long total, long bytesPerSecond) {
                            notifyInstallBytes(done, total, bytesPerSecond);
                        }
                    }, installCancelled);
                    installPercent = 90;
                    main.post(TerminalService.this::updateNotification);
                }
                if (!RuntimePackInstaller.isInstalled(TerminalService.this)) {
                    if (installCancelled.get()) throw new IllegalStateException("安装已取消");
                    installing = true;
                    notifyInstallLog("开始安装 runtime 依赖");
                    notifyInstallProgress(ubuntuInstalled ? 0 : 90, "准备终端");
                    int base = ubuntuInstalled ? 0 : 90;
                    int span = ubuntuInstalled ? 98 : 8;
                    RuntimePackInstaller.ensureInstalled(TerminalService.this, new RuntimePackInstaller.Listener() {
                        @Override
                        public void onProgress(int percent, String message) {
                            installPercent = base + percent * span / 100;
                            notifyInstallProgress(installPercent, message);
                        }

                        @Override
                        public void onLog(String line) {
                            notifyInstallLog(line);
                        }
                    });
                    installing = false;
                    installPercent = 100;
                    main.post(TerminalService.this::updateNotification);
                }
                if (installCancelled.get()) throw new IllegalStateException("安装已取消");
                notifyInstallProgress(100, "安装完成");
                PRootEngine localEngine = ensureEngine();
                SshServerManager.get(TerminalService.this).onRuntimeReady();
                AppineWelcome.ensureInstalled(TerminalService.this);
                TerminalProfile.ensure(TerminalService.this);
                String workDir = requestedWorkDir == null || requestedWorkDir.trim().isEmpty()
                        ? "/root" : requestedWorkDir.trim();
                PRootConfig.Builder builder = new PRootConfig.Builder()
                        .setWorkDir(workDir)
                        .setFakeRoot(true)
                        .setExecutable("/bin/sh")
                        .addArg("-c")
                        .addArg("/bin/sh /etc/appine-welcome 2>/dev/null || true; "
                                + "if [ -x /bin/bash ]; then exec /bin/bash; else exec /bin/sh; fi");
                StorageMountResolver.apply(TerminalService.this, builder);
                EnvironmentVariableResolver.apply(TerminalService.this, builder);
                PluginEnvironmentResolver.apply(TerminalService.this, builder);
                PRootConfig config = builder.build();
                List<String> command = localEngine.buildCommandLine(config);
                Map<String, String> environment = localEngine.buildEnvironment(config);
                String[] args = command.toArray(new String[0]);
                String[] env = new String[environment.size()];
                int index = 0;
                for (Map.Entry<String, String> entry : environment.entrySet()) {
                    env[index++] = entry.getKey() + "=" + entry.getValue();
                }
                String shellPath = command.get(0);
                String cwd = localEngine.getFilesDir().getAbsolutePath();
                main.post(() -> {
                    try {
                        String id = UUID.randomUUID().toString();
                        String label = requestedLabel == null || requestedLabel.trim().isEmpty()
                                ? "Session " + nextSessionNumber++
                                : requestedLabel.trim();
                        TerminalSession session = new TerminalSession(shellPath, cwd, args, env, 2000, serviceClient);
                        SessionRecord record = new SessionRecord(id, label, session);
                        synchronized (sessions) {
                            sessions.add(record);
                        }
                        creating = false;
                        notifyEngineStatus("", false);
                        notifySessions();
                        if (callback != null) callback.onCreated(record);
                    } catch (Throwable failure) {
                        creating = false;
                        Log.e(TAG, "Unable to create terminal session", failure);
                        notifyEngineStatus(failure.getMessage() == null ? "Unable to start session" : failure.getMessage(), true);
                        if (callback != null) callback.onError(failure.getMessage() == null ? "Unable to start session" : failure.getMessage());
                    }
                });
            } catch (Throwable failure) {
                creating = false;
                installing = false;
                boolean cancelled = installCancelled.get();
                Log.e(TAG, "Unable to prepare Linux environment", failure);
                String message = cancelled ? "安装已取消"
                        : (failure.getMessage() == null ? "Unable to start Ubuntu" : failure.getMessage());
                notifyEngineStatus(message, true);
                notifyInstallLog(cancelled ? "安装已取消" : "安装失败: " + message);
                main.post(TerminalService.this::updateNotification);
                if (callback != null) callback.onError(message);
            }
        });
    }

    private void createRemoteSession(String serverId, String requestedLabel) {
        if (serverId == null || serverId.isEmpty()) return;
        notifyEngineStatus("正在连接 SSH 服务器…", false);
        executor.execute(() -> {
            try {
                SshRemoteSession remote = SshClientManager.openSession(
                        TerminalService.this, serverId, 80, 24);
                String label = requestedLabel == null || requestedLabel.trim().isEmpty()
                        ? "SSH" : requestedLabel.trim();
                TerminalSession session = new TerminalSession(label, 2000, serviceClient,
                        new SshTerminalBackend(remote));
                String id = UUID.randomUUID().toString();
                SessionRecord record = new SessionRecord(id, label, session);
                synchronized (sessions) {
                    sessions.add(record);
                }
                notifyEngineStatus("", false);
                notifySessions();
            } catch (Throwable failure) {
                String text = failure.getMessage() == null ? failure.toString() : failure.getMessage();
                notifyEngineStatus("SSH 连接失败：" + text, true);
            }
        });
    }

    public void closeSession(String id) {
        SessionRecord record;
        synchronized (sessions) {
            record = findByIdLocked(id);
            if (record != null) sessions.remove(record);
        }
        if (record == null) return;
        notifySessions();
        try {
            record.session.finishIfRunning();
        } catch (Throwable failure) {
            Log.w(TAG, "Unable to finish session", failure);
        }
    }

    public void renameSession(String id, String label) {
        if (label == null || label.trim().isEmpty()) return;
        SessionRecord record;
        synchronized (sessions) {
            record = findByIdLocked(id);
            if (record != null) record.label = label.trim();
        }
        if (record != null) notifySessions();
    }

    public void closeAllSessions() {
        closeAllSessionsInternal();
        notifySessions();
    }

    private void closeAllSessionsInternal() {
        List<SessionRecord> copy;
        synchronized (sessions) {
            copy = new ArrayList<>(sessions);
            sessions.clear();
        }
        for (SessionRecord record : copy) {
            try {
                record.session.finishIfRunning();
            } catch (Throwable failure) {
                Log.w(TAG, "Unable to finish session", failure);
            }
        }
    }

    private PRootEngine ensureEngine() {
        if (engineReady) return engine;
        synchronized (this) {
            if (engineReady) return engine;
            if (engine == null) engine = new PRootEngine(this);
            if (!engine.initialize()) {
                throw new IllegalStateException("PRoot initialization failed");
            }
            engineReady = true;
            return engine;
        }
    }

    private SessionRecord find(TerminalSession session) {
        synchronized (sessions) {
            for (SessionRecord record : sessions) {
                if (record.session == session) return record;
            }
        }
        return null;
    }

    private SessionRecord findByIdLocked(String id) {
        for (SessionRecord record : sessions) {
            if (record.id.equals(id)) return record;
        }
        return null;
    }

    private void notifySessions() {
        if (Looper.myLooper() == Looper.getMainLooper()) {
            if (listener != null) listener.onSessionsChanged();
            updateNotification();
        } else {
            main.post(() -> {
                if (listener != null) listener.onSessionsChanged();
                updateNotification();
            });
        }
    }

    private void notifyEngineStatus(String message, boolean error) {
        if (Looper.myLooper() == Looper.getMainLooper()) {
            if (listener != null) listener.onEngineStatus(message, error);
        } else {
            main.post(() -> {
                if (listener != null) listener.onEngineStatus(message, error);
            });
        }
    }

    private void notifyInstallProgress(int percent, String message) {
        if (Looper.myLooper() == Looper.getMainLooper()) {
            if (listener != null) listener.onInstallProgress(percent, message);
            updateNotification();
        } else {
            main.post(() -> {
                if (listener != null) listener.onInstallProgress(percent, message);
                updateNotification();
            });
        }
    }

    private void notifyInstallLog(String line) {
        if (line == null || line.trim().isEmpty()) return;
        if (Looper.myLooper() == Looper.getMainLooper()) {
            if (listener != null) listener.onInstallLog(line);
        } else {
            main.post(() -> {
                if (listener != null) listener.onInstallLog(line);
            });
        }
    }

    private void notifyInstallBytes(long done, long total, long bytesPerSecond) {
        if (Looper.myLooper() == Looper.getMainLooper()) {
            if (listener != null) listener.onInstallBytes(done, total, bytesPerSecond);
        } else {
            main.post(() -> {
                if (listener != null) listener.onInstallBytes(done, total, bytesPerSecond);
            });
        }
    }

    private void updateNotification() {
        NotificationManager manager = (NotificationManager) getSystemService(NOTIFICATION_SERVICE);
        if (manager != null) manager.notify(NOTIFICATION_ID, buildNotification());
    }

    /** Re-post after POST_NOTIFICATIONS is granted, so the entry appears immediately. */
    public void refreshNotification() {
        if (Looper.myLooper() == Looper.getMainLooper()) {
            updateNotification();
        } else {
            main.post(this::updateNotification);
        }
    }

    private void createNotificationChannel() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return;
        NotificationManager manager = (NotificationManager) getSystemService(NOTIFICATION_SERVICE);
        if (manager == null) return;
        NotificationChannel channel = new NotificationChannel(
                CHANNEL_ID,
                getString(R.string.notification_channel_name),
                NotificationManager.IMPORTANCE_LOW);
        channel.setDescription(getString(R.string.notification_channel_description));
        channel.setShowBadge(false);
        manager.createNotificationChannel(channel);
    }

    private Notification buildNotification() {
        int count;
        String latestLabel = null;
        synchronized (sessions) {
            count = sessions.size();
            for (int i = sessions.size() - 1; i >= 0; i--) {
                SessionRecord record = sessions.get(i);
                if (!record.isRunning()) continue;
                latestLabel = record.title != null && !record.title.isEmpty()
                        ? record.title : record.label;
                break;
            }
        }

        Intent openIntent = new Intent(this, MainActivity.class)
                .addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP | Intent.FLAG_ACTIVITY_SINGLE_TOP);
        PendingIntent openPending = PendingIntent.getActivity(
                this, 0, openIntent, pendingIntentFlags());

        Intent newIntent = new Intent(this, TerminalService.class).setAction(ACTION_NEW_SESSION);
        PendingIntent newPending = PendingIntent.getService(
                this, 1, newIntent, pendingIntentFlags());

        Intent stopIntent = new Intent(this, StopSessionsActivity.class)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TOP);
        PendingIntent stopPending = PendingIntent.getActivity(
                this, 2, stopIntent, pendingIntentFlags());

        Notification.Builder builder = Build.VERSION.SDK_INT >= Build.VERSION_CODES.O
                ? new Notification.Builder(this, CHANNEL_ID)
                : new Notification.Builder(this);
        String text = installing
                ? getString(R.string.notification_installing, installPercent)
                : count > 0
                ? getString(R.string.notification_text, count)
                : getString(R.string.notification_text_idle);

        String subText = null;
        SshServerManager.State ssh = SshServerManager.get(this).getState();
        if (ssh != null && ssh.kind == SshServerManager.Kind.RUNNING
                && ssh.host != null && !ssh.host.isEmpty()) {
            subText = getString(R.string.notification_ssh_running, ssh.host, ssh.port);
        } else if (latestLabel != null) {
            subText = latestLabel;
        }

        builder.setSmallIcon(R.drawable.ic_stat_terminal)
                .setContentTitle(getString(R.string.notification_title))
                .setContentText(text)
                .setContentIntent(openPending)
                .setOngoing(true)
                .setOnlyAlertOnce(true)
                .setShowWhen(false)
                .setVisibility(Notification.VISIBILITY_PUBLIC)
                .addAction(android.R.drawable.ic_input_add, getString(R.string.notification_new), newPending)
                .addAction(android.R.drawable.ic_menu_close_clear_cancel, getString(R.string.notification_stop), stopPending);
        if (subText != null) builder.setSubText(subText);
        return builder.build();
    }

    private static int pendingIntentFlags() {
        int flags = PendingIntent.FLAG_UPDATE_CURRENT;
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) flags |= PendingIntent.FLAG_IMMUTABLE;
        return flags;
    }
}
