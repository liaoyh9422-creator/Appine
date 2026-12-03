package com.appine.ssh.server;

import android.content.Context;
import android.net.wifi.WifiManager;
import android.os.Handler;
import android.os.Looper;
import android.os.PowerManager;
import android.util.Log;

import com.appine.rootfs.RuntimePackInstaller;
import com.appine.rootfs.UbuntuInstaller;
import com.appine.ubuntu.UbuntuShell;

import java.io.BufferedReader;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.net.Inet4Address;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.NetworkInterface;
import java.net.Socket;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/** OpenSSH server inside the Ubuntu sandbox, aligned with TaiXu's SSH remote access. */
public final class SshServerManager {
    private static final String TAG = "AppineSshServer";
    private static final int MAX_LOGS = 300;
    private static final int STARTUP_TIMEOUT_MS = 60_000;
    private static final int PORT_FREE_TIMEOUT_MS = 5_000;

    public enum Kind { STOPPED, INSTALLING, STARTING, RUNNING, FAILED }

    public static final class State {
        public final Kind kind;
        public final int port;
        public final String host;
        public final String message;
        public final boolean installed;

        State(Kind kind, int port, String host, String message, boolean installed) {
            this.kind = kind;
            this.port = port;
            this.host = host;
            this.message = message;
            this.installed = installed;
        }

        public boolean busy() {
            return kind == Kind.INSTALLING || kind == Kind.STARTING;
        }
    }

    public interface Listener {
        void onStateChanged(State state);
    }

    private static volatile SshServerManager instance;

    private final Context context;
    private final SshServerPreferences preferences;
    private final Handler main = new Handler(Looper.getMainLooper());
    private final ExecutorService worker = Executors.newSingleThreadExecutor();
    private final CopyOnWriteArrayList<Listener> listeners = new CopyOnWriteArrayList<>();
    private final Object stateLock = new Object();
    private final ArrayDeque<String> logs = new ArrayDeque<>();

    private State state;
    private UbuntuShell.Task process;
    private Thread monitor;
    private volatile boolean stopping;
    private PowerManager.WakeLock wakeLock;
    private WifiManager.WifiLock wifiLock;

    private SshServerManager(Context context) {
        this.context = context.getApplicationContext();
        this.preferences = new SshServerPreferences(this.context);
        this.state = new State(Kind.STOPPED, preferences.port(), null, null, false);
    }

    public static synchronized void init(Context context) {
        if (instance == null) instance = new SshServerManager(context);
    }

    public static SshServerManager get(Context context) {
        init(context);
        return instance;
    }

    public void addListener(Listener listener) {
        listeners.addIfAbsent(listener);
        listener.onStateChanged(getState());
    }

    public void removeListener(Listener listener) {
        listeners.remove(listener);
    }

    public State getState() {
        synchronized (stateLock) {
            return state;
        }
    }

    public List<String> getLogs() {
        synchronized (logs) {
            return new ArrayList<>(logs);
        }
    }

    public boolean enabled() { return preferences.enabled(); }
    public int port() { return preferences.port(); }
    public String authorizedKeys() { return preferences.authorizedKeys(); }
    public boolean passwordAuthEnabled() { return preferences.passwordAuthEnabled(); }
    public boolean passwordConfigured() { return preferences.passwordConfigured(); }

    private void publish() {
        State snapshot;
        synchronized (stateLock) { snapshot = state; }
        main.post(() -> {
            for (Listener listener : listeners) listener.onStateChanged(snapshot);
        });
    }

    private void setState(Kind kind, int port, String host, String message, boolean installed) {
        synchronized (stateLock) {
            state = new State(kind, port, host, message, installed);
        }
        publish();
    }

    public void setEnabled(boolean enabled) {
        preferences.setEnabled(enabled);
        if (!enabled) {
            worker.execute(this::stopInternal);
        } else {
            worker.execute(this::startIfPossible);
        }
    }

    /** Called when TerminalService starts. */
    public void onServiceStarted() {
        worker.execute(() -> {
            if (preferences.enabled() && UbuntuInstaller.isInstalled(context)) startIfPossible();
            else refreshInternal();
        });
    }

    /** Called after Ubuntu/PRoot becomes ready. */
    public void onRuntimeReady() {
        worker.execute(() -> {
            if (preferences.enabled()) startIfPossible();
        });
    }

    public void onServiceStopped() {
        worker.execute(this::stopInternal);
    }

    public void refresh() {
        worker.execute(this::refreshInternal);
    }

    private void refreshInternal() {
        if (process != null && process.isAlive()) return;
        boolean installed = probeSshd();
        setState(Kind.STOPPED, preferences.port(), null, null, installed);
    }

    public String savePort(int port) {
        if (port < 1024 || port > 65535) return "SSH 端口必须在 1024..65535 之间";
        preferences.setPort(port);
        if (state.kind == Kind.RUNNING) worker.execute(this::restart);
        return null;
    }

    public String saveAuthorizedKeys(String keys) {
        String normalized = SshServerCommandFactory.normalizeAuthorizedKeys(keys);
        if (normalized.startsWith("SSH 公钥")) return normalized;
        boolean passwordAvailable = preferences.passwordAuthEnabled() && preferences.passwordConfigured();
        preferences.setAuthorizedKeys(normalized);
        if (normalized.isEmpty() && !passwordAvailable) {
            preferences.setEnabled(false);
            worker.execute(this::stopInternal);
            return null;
        }
        if (state.kind == Kind.RUNNING) worker.execute(this::restart);
        return null;
    }

    public String savePassword(String password) {
        String normalized = SshServerCommandFactory.normalizePassword(password);
        if (normalized.startsWith("SSH 密码")) return normalized;
        try {
            preferences.setPassword(normalized);
            preferences.setPasswordAuthEnabled(true);
        } catch (Throwable failure) {
            return failure.getMessage() == null ? "无法保存 SSH 密码" : failure.getMessage();
        }
        if (state.kind == Kind.RUNNING) worker.execute(this::restart);
        return null;
    }

    public String setPasswordAuthEnabled(boolean enabled) {
        if (enabled && !preferences.passwordConfigured()) return "请先设置 SSH 登录密码";
        if (!enabled && preferences.authorizedKeys().isEmpty() && preferences.enabled()) {
            return "请先添加 SSH 公钥，或关闭 SSH 服务后再停用密码登录";
        }
        preferences.setPasswordAuthEnabled(enabled);
        if (state.kind == Kind.RUNNING) worker.execute(this::restart);
        return null;
    }

    public String clearPassword() {
        preferences.setPasswordAuthEnabled(false);
        preferences.setPassword(null);
        if (preferences.authorizedKeys().isEmpty()) {
            preferences.setEnabled(false);
            worker.execute(this::stopInternal);
        } else if (state.kind == Kind.RUNNING) {
            worker.execute(this::restart);
        }
        return null;
    }

    private void startIfPossible() {
        if (state.kind == Kind.RUNNING || state.kind == Kind.INSTALLING || state.kind == Kind.STARTING) return;
        if (!UbuntuInstaller.isInstalled(context)) {
            setState(Kind.FAILED, preferences.port(), null, "Ubuntu 还没有安装，请先安装 Ubuntu", false);
            return;
        }
        startInternal();
    }

    private void restart() {
        stopInternal();
        if (preferences.enabled()) startInternal();
    }

    private void startInternal() {
        stopping = false;
        UbuntuShell.Task task = null;
        boolean installed = false;
        try {
            if (!RuntimePackInstaller.isInstalled(context)) {
                setState(Kind.INSTALLING, preferences.port(), null, null, false);
                RuntimePackInstaller.ensureInstalled(context, (percent, message) -> {
                    if (message != null && !message.trim().isEmpty()) addLog(message);
                });
            }
            installed = probeSshd();
            if (!installed) {
                setState(Kind.INSTALLING, preferences.port(), null, null, false);
                UbuntuShell.Result install = UbuntuShell.exec(context,
                        SshServerCommandFactory.installCommand(), 900, true,
                        line -> { if (!line.trim().isEmpty()) addLog(line); });
                if (install.exitCode != 0 || !probeSshd()) {
                    throw new IllegalStateException(lastLine(install.output,
                            "OpenSSH 安装失败"));
                }
                installed = true;
            }
            int port = preferences.port();
            String keys = SshServerCommandFactory.normalizeAuthorizedKeys(preferences.authorizedKeys());
            if (keys.startsWith("SSH 公钥")) throw new IllegalStateException(keys);
            String password = preferences.passwordAuthEnabled() ? preferences.readPassword() : null;
            if (password != null) {
                String normalized = SshServerCommandFactory.normalizePassword(password);
                if (normalized.startsWith("SSH 密码")) throw new IllegalStateException(normalized);
                password = normalized;
            }
            if (keys.isEmpty() && password == null) {
                throw new IllegalStateException("请先设置 SSH 登录密码或添加至少一个公钥");
            }
            setState(Kind.STARTING, port, null, null, true);
            UbuntuShell.Result configure = UbuntuShell.exec(context,
                    SshServerCommandFactory.configureCommand(port, keys, password, "0.0.0.0"),
                    60, true, line -> { if (!line.trim().isEmpty()) addLog(line); });
            if (configure.exitCode != 0) {
                throw new IllegalStateException(lastLine(configure.output, "SSH 配置校验失败"));
            }
            cleanupStale(port);
            task = UbuntuShell.start(context, SshServerCommandFactory.startCommand(), true);
            process = task;
            if (!waitForPort(port, task)) {
                throw new IllegalStateException("SSH 未在 " + (STARTUP_TIMEOUT_MS / 1000) + " 秒内就绪");
            }
            setState(Kind.RUNNING, port, localIpv4Address(), null, true);
            acquireLocks();
            startMonitor(task);
        } catch (Throwable failure) {
            if (task != null) {
                try { task.cancel(); } catch (Throwable ignored) {}
            }
            process = null;
            releaseLocks();
            String message = failure.getMessage() == null ? failure.toString() : failure.getMessage();
            Log.w(TAG, "SSH start failed", failure);
            setState(Kind.FAILED, preferences.port(), null, message, installed);
        }
    }

    private boolean probeSshd() {
        UbuntuShell.Result result = UbuntuShell.exec(context,
                "SSHD=$(command -v sshd) || exit 1\n"
                        + "ldd \"$SSHD\" 2>&1 | grep -q 'not found' && exit 1\n"
                        + "exit 0", 15, true, null);
        return result.exitCode == 0;
    }

    private void cleanupStale(int port) {
        UbuntuShell.exec(context, SshServerCommandFactory.cleanupCommand(), 15, true, null);
        long deadline = System.currentTimeMillis() + PORT_FREE_TIMEOUT_MS;
        while (System.currentTimeMillis() < deadline) {
            if (!isPortBusy(port)) return;
            try { Thread.sleep(100); } catch (InterruptedException interrupted) {
                Thread.currentThread().interrupt();
                break;
            }
        }
        if (isPortBusy(port)) throw new IllegalStateException("SSH 端口 " + port + " 仍被旧进程占用，无法启动");
    }

    private boolean waitForPort(int port, UbuntuShell.Task task) {
        long deadline = System.currentTimeMillis() + STARTUP_TIMEOUT_MS;
        while (System.currentTimeMillis() < deadline) {
            if (task != null && !task.isAlive()) return false;
            if (isPortBusy(port)) return true;
            try { Thread.sleep(250); } catch (InterruptedException interrupted) {
                Thread.currentThread().interrupt();
                return false;
            }
        }
        return false;
    }

    private boolean isPortBusy(int port) {
        try (Socket socket = new Socket()) {
            socket.connect(new InetSocketAddress("127.0.0.1", port), 250);
            return true;
        } catch (Throwable ignored) {
            return false;
        }
    }

    private void startMonitor(final UbuntuShell.Task task) {
        monitor = new Thread(() -> {
            StringBuilder output = new StringBuilder();
            try (BufferedReader reader = new BufferedReader(new InputStreamReader(task.output()))) {
                String line;
                while ((line = reader.readLine()) != null) {
                    output.append(line).append('\n');
                    addLog(line);
                }
            } catch (Throwable ignored) {
            }
            int exit = -1;
            try { exit = task.waitFor(); } catch (Throwable ignored) {}
            if (process == task && !stopping) {
                process = null;
                releaseLocks();
                String detail = lastLine(output.toString(), "SSH 服务进程已退出");
                setState(Kind.FAILED, preferences.port(), null,
                        detail + (exit >= 0 ? " (exit " + exit + ")" : ""), true);
            }
        }, "appine-ssh-monitor");
        monitor.setDaemon(true);
        monitor.start();
    }

    private void stopInternal() {
        stopping = true;
        UbuntuShell.Task task = process;
        process = null;
        if (task != null) {
            try { task.cancel(); } catch (Throwable ignored) {}
        }
        Thread monitorThread = monitor;
        monitor = null;
        if (monitorThread != null && monitorThread != Thread.currentThread()) {
            try { monitorThread.join(2_000); } catch (InterruptedException interrupted) {
                Thread.currentThread().interrupt();
            }
        }
        try {
            UbuntuShell.exec(context, SshServerCommandFactory.cleanupCommand(), 15, true, null);
        } catch (Throwable ignored) {}
        releaseLocks();
        stopping = false;
        setState(Kind.STOPPED, preferences.port(), null, null, probeSshd());
    }

    private void acquireLocks() {
        try {
            PowerManager power = (PowerManager) context.getSystemService(Context.POWER_SERVICE);
            if (power != null && (wakeLock == null || !wakeLock.isHeld())) {
                wakeLock = power.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "Appine::SshServer");
                wakeLock.setReferenceCounted(false);
                wakeLock.acquire(12 * 60 * 60 * 1000L);
            }
        } catch (Throwable failure) {
            Log.w(TAG, "Cannot acquire wake lock", failure);
        }
        try {
            WifiManager wifi = (WifiManager) context.getApplicationContext()
                    .getSystemService(Context.WIFI_SERVICE);
            if (wifi != null && (wifiLock == null || !wifiLock.isHeld())) {
                wifiLock = wifi.createWifiLock(WifiManager.WIFI_MODE_FULL_HIGH_PERF, "Appine::SshServer");
                wifiLock.setReferenceCounted(false);
                wifiLock.acquire();
            }
        } catch (Throwable failure) {
            Log.w(TAG, "Cannot acquire Wi-Fi lock", failure);
        }
    }

    private void releaseLocks() {
        try {
            if (wakeLock != null && wakeLock.isHeld()) wakeLock.release();
        } catch (Throwable ignored) {}
        wakeLock = null;
        try {
            if (wifiLock != null && wifiLock.isHeld()) wifiLock.release();
        } catch (Throwable ignored) {}
        wifiLock = null;
    }

    private void addLog(String line) {
        if (line == null) return;
        synchronized (logs) {
            logs.addLast(line);
            while (logs.size() > MAX_LOGS) logs.removeFirst();
        }
    }

    private static String lastLine(String text, String fallback) {
        if (text == null) return fallback;
        String[] lines = text.split("\n");
        for (int i = lines.length - 1; i >= 0; i--) {
            String value = lines[i].trim();
            if (!value.isEmpty()) return value;
        }
        return fallback;
    }

    public static String localIpv4Address() {
        try {
            for (NetworkInterface network : Collections.list(NetworkInterface.getNetworkInterfaces())) {
                if (!network.isUp() || network.isLoopback()) continue;
                for (InetAddress address : Collections.list(network.getInetAddresses())) {
                    if (address instanceof Inet4Address && !address.isLoopbackAddress()
                            && address.isSiteLocalAddress()) {
                        return address.getHostAddress();
                    }
                }
            }
        } catch (Throwable ignored) {}
        return null;
    }
}
