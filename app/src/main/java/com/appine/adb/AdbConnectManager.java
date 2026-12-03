package com.appine.adb;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.database.ContentObserver;
import android.net.ConnectivityManager;
import android.net.Network;
import android.net.NetworkCapabilities;
import android.net.NetworkRequest;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.provider.Settings;
import android.util.Log;

import androidx.core.app.NotificationCompat;
import androidx.core.app.Person;
import androidx.core.app.RemoteInput;

import com.appine.DeviceAccessActivity;
import com.appine.R;
import com.appine.device.DeviceAccess;
import com.appine.device.RootShell;
import com.appine.device.ShizukuShell;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * ADB mode, aligned with AntiGem: the adb inside the Ubuntu rootfs is paired over Wireless
 * debugging. Ports are found over mDNS, the pairing code is typed into a notification (so the
 * Settings pairing dialog stays open), and the connection is re-made whenever Wireless debugging
 * turns back on.
 */
public final class AdbConnectManager {
    private static final String TAG = "AppineAdbConnect";
    public static final String PREFS = "appine_adb";
    public static final String PAIRING_SERVICE = "_adb-tls-pairing._tcp";
    public static final String CONNECT_SERVICE = "_adb-tls-connect._tcp";
    private static final String ADB_WIFI_ENABLED = "adb_wifi_enabled";
    private static final String CHANNEL_ID = "appine_adb_pairing";
    public static final int PAIRING_NOTIFICATION_ID = 4310;
    private static final int RESULT_NOTIFICATION_ID = 4311;
    public static final String KEY_PAIRING_CODE = "pairing_code";
    public static final String DEFAULT_HOST = "localhost";
    public static final int DEFAULT_WIRELESS_IDLE_OFF_MIN = 10;
    public static final int[] WIRELESS_IDLE_OFF_CHOICES = {0, 5, 10, 15, 30, 60};
    private static final String WRITE_SECURE_SETTINGS = "android.permission.WRITE_SECURE_SETTINGS";
    private static final String WIRELESS_BY_APPINE = "wireless_turned_on_by_appine";
    private static final Pattern DIGITS = Pattern.compile("\\d+");

    public interface Listener {
        void onStateChanged(State state);
    }

    public static final class Device {
        public final String serial;
        public final String state;

        public Device(String serial, String state) {
            this.serial = serial;
            this.state = state;
        }
    }

    public static final class Pairing {
        public enum Kind { IDLE, SEARCHING, READY, IN_PROGRESS, PAIRED, FAILED }

        public final Kind kind;
        public final int port;
        public final String message;

        private Pairing(Kind kind, int port, String message) {
            this.kind = kind;
            this.port = port;
            this.message = message;
        }

        public static Pairing idle() { return new Pairing(Kind.IDLE, -1, null); }
        public static Pairing searching() { return new Pairing(Kind.SEARCHING, -1, null); }
        public static Pairing ready(int port) { return new Pairing(Kind.READY, port, null); }
        public static Pairing inProgress(int port) { return new Pairing(Kind.IN_PROGRESS, port, null); }
        public static Pairing paired() { return new Pairing(Kind.PAIRED, -1, null); }
        public static Pairing failed(String message, int port) { return new Pairing(Kind.FAILED, port, message); }
    }

    public static final class State {
        public Boolean adbInstalled;
        public String adbVersion;
        public String adbBroken;
        public boolean refreshing;
        public boolean installing;
        public List<String> installLog = new ArrayList<>();
        public String installError;
        public List<Device> devices = new ArrayList<>();
        public String busy;
        public String message;
        public boolean isError;
        public Pairing pairing = Pairing.idle();
        public String host = DEFAULT_HOST;
        public boolean autoReconnect = true;
        public boolean pairedOnce;
        public boolean autoWireless;
        public int wirelessIdleOffMin = DEFAULT_WIRELESS_IDLE_OFF_MIN;
        public boolean secureSettings;
        public boolean grantingSecureSettings;

        public State() {
        }

        public State(State other) {
            adbInstalled = other.adbInstalled;
            adbVersion = other.adbVersion;
            adbBroken = other.adbBroken;
            refreshing = other.refreshing;
            installing = other.installing;
            installLog = new ArrayList<>(other.installLog);
            installError = other.installError;
            devices = new ArrayList<>(other.devices);
            busy = other.busy;
            message = other.message;
            isError = other.isError;
            pairing = other.pairing;
            host = other.host;
            autoReconnect = other.autoReconnect;
            pairedOnce = other.pairedOnce;
            autoWireless = other.autoWireless;
            wirelessIdleOffMin = other.wirelessIdleOffMin;
            secureSettings = other.secureSettings;
            grantingSecureSettings = other.grantingSecureSettings;
        }

        public Device connectedDevice() {
            for (Device device : devices) {
                if ("device".equals(device.state)) return device;
            }
            return null;
        }
    }

    private static volatile AdbConnectManager instance;

    private final Context context;
    private final SharedPreferences prefs;
    private final Handler main = new Handler(Looper.getMainLooper());
    private final ExecutorService worker = Executors.newSingleThreadExecutor();
    private final CopyOnWriteArrayList<Listener> listeners = new CopyOnWriteArrayList<>();
    private final Object stateLock = new Object();
    private State state = new State();

    private boolean observed;
    private volatile boolean pairingActive;
    private MdnsScanner pairingScanner;
    private Runnable pairingTimeout;
    private Runnable wirelessOffJob;

    private AdbConnectManager(Context context) {
        this.context = context.getApplicationContext();
        this.prefs = this.context.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
        state.host = prefs.getString("host", DEFAULT_HOST);
        state.autoReconnect = prefs.getBoolean("auto_reconnect", true);
        state.pairedOnce = prefs.getBoolean("paired_once", false);
        state.autoWireless = prefs.getBoolean("auto_wireless", false);
        state.wirelessIdleOffMin = prefs.getInt("wireless_idle_off_min", DEFAULT_WIRELESS_IDLE_OFF_MIN);
        state.secureSettings = hasSecureSettings();
        ensureChannel();
        observeSystemSettings();
        if (prefs.getBoolean(WIRELESS_BY_APPINE, false)) scheduleWirelessOff();
        if (isWirelessDebuggingOn(context)) maybeAutoConnect();
        else main.postDelayed(this::maybeTurnOnWireless, 2000);
    }

    public static synchronized void init(Context context) {
        if (instance == null) instance = new AdbConnectManager(context);
    }

    public static AdbConnectManager get(Context context) {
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
            return new State(state);
        }
    }

    private void publish() {
        final State snapshot;
        synchronized (stateLock) {
            snapshot = new State(state);
        }
        main.post(() -> {
            for (Listener listener : listeners) listener.onStateChanged(snapshot);
        });
    }

    private void report(String message, boolean isError) {
        synchronized (stateLock) {
            state.message = message;
            state.isError = isError;
        }
        publish();
    }

    public void clearMessage() {
        synchronized (stateLock) {
            state.message = null;
            state.isError = false;
        }
        publish();
    }

    // ---------------- settings ----------------

    public static boolean isDeveloperOptionsOn(Context context) {
        try {
            return Settings.Global.getInt(context.getContentResolver(),
                    Settings.Global.DEVELOPMENT_SETTINGS_ENABLED, 0) == 1;
        } catch (Throwable ignored) {
            return false;
        }
    }

    public static boolean isWirelessDebuggingOn(Context context) {
        try {
            return Settings.Global.getInt(context.getContentResolver(), ADB_WIFI_ENABLED, 0) == 1;
        } catch (Throwable ignored) {
            return false;
        }
    }

    public static boolean isWirelessDebuggingSupported() {
        return Build.VERSION.SDK_INT >= Build.VERSION_CODES.R;
    }

    /** Opens Developer options scrolled to Wireless debugging, or About phone when they are off. */
    public static void openWirelessDebuggingSettings(Context context) {
        Intent intent;
        if (isDeveloperOptionsOn(context)) {
            Bundle args = new Bundle();
            args.putString(":settings:fragment_args_key", "toggle_adb_wireless");
            intent = new Intent(Settings.ACTION_APPLICATION_DEVELOPMENT_SETTINGS)
                    .putExtra(":settings:fragment_args_key", "toggle_adb_wireless")
                    .putExtra(":settings:show_fragment_args", args);
        } else {
            intent = new Intent(Settings.ACTION_DEVICE_INFO_SETTINGS);
        }
        try {
            context.startActivity(intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
        } catch (Throwable failure) {
            try {
                context.startActivity(new Intent(Settings.ACTION_SETTINGS)
                        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
            } catch (Throwable ignored) {}
        }
    }

    public void setHost(String host) {
        String value = host == null || host.trim().isEmpty() ? DEFAULT_HOST : host.trim();
        prefs.edit().putString("host", value).apply();
        synchronized (stateLock) { state.host = value; }
        publish();
    }

    public void setAutoReconnect(boolean enabled) {
        prefs.edit().putBoolean("auto_reconnect", enabled).apply();
        synchronized (stateLock) { state.autoReconnect = enabled; }
        publish();
        if (enabled && isWirelessDebuggingOn(context)) maybeAutoConnect();
    }

    public void setWirelessIdleOff(int minutes) {
        prefs.edit().putInt("wireless_idle_off_min", minutes).apply();
        synchronized (stateLock) { state.wirelessIdleOffMin = minutes; }
        publish();
        if (prefs.getBoolean(WIRELESS_BY_APPINE, false)) scheduleWirelessOff();
        else cancelWirelessOff();
    }

    private boolean hasSecureSettings() {
        try {
            return context.checkSelfPermission(WRITE_SECURE_SETTINGS) == PackageManager.PERMISSION_GRANTED;
        } catch (Throwable ignored) {
            return false;
        }
    }

    public void setAutoWireless(final boolean enabled) {
        worker.execute(() -> {
            if (!enabled) {
                prefs.edit().putBoolean("auto_wireless", false).apply();
                synchronized (stateLock) { state.autoWireless = false; }
                publish();
                return;
            }
            synchronized (stateLock) { state.grantingSecureSettings = true; }
            publish();
            String error;
            try {
                error = hasSecureSettings() ? null : grantSecureSettings();
            } finally {
                synchronized (stateLock) { state.grantingSecureSettings = false; }
                publish();
            }
            if (error != null) {
                report(error, true);
                return;
            }
            prefs.edit().putBoolean("auto_wireless", true).apply();
            synchronized (stateLock) {
                state.autoWireless = true;
                state.secureSettings = true;
            }
            publish();
            report("无线调试会自动重新打开", false);
            maybeTurnOnWireless();
        });
    }

    /** pm grant WRITE_SECURE_SETTINGS through adb, Shizuku or root. Returns null on success. */
    private String grantSecureSettings() {
        String command = "pm grant " + context.getPackageName() + " " + WRITE_SECURE_SETTINGS;
        List<String> tried = new ArrayList<>();
        Device device = getState().connectedDevice();
        if (device != null) {
            UbuntuAdb.Result result = UbuntuAdb.exec(context,
                    "adb -s " + quote(device.serial) + " shell " + quote(command), 25, false, null);
            tried.add("adb: " + (result.output.isEmpty() ? "exit " + result.exitCode : result.output));
        }
        if (!hasSecureSettings() && ShizukuShell.isReady()) {
            DeviceAccess.Result result = DeviceAccess.shell(context, command, 25, DeviceAccess.Mode.SHIZUKU);
            tried.add("Shizuku: " + (result.output.isEmpty() ? "exit " + result.exitCode : result.output));
        }
        if (!hasSecureSettings() && RootShell.isGranted()) {
            DeviceAccess.Result result = DeviceAccess.shell(context, command, 25, DeviceAccess.Mode.ROOT);
            tried.add("Root: " + (result.output.isEmpty() ? "exit " + result.exitCode : result.output));
        }
        if (hasSecureSettings()) return null;
        return tried.isEmpty()
                ? "需要先连接 ADB，或设置好 Shizuku / Root，才能授予 WRITE_SECURE_SETTINGS"
                : "授予失败：" + String.join("；", tried);
    }

    private boolean onWifi() {
        try {
            ConnectivityManager manager =
                    (ConnectivityManager) context.getSystemService(Context.CONNECTIVITY_SERVICE);
            if (manager == null) return false;
            for (Network network : manager.getAllNetworks()) {
                NetworkCapabilities caps = manager.getNetworkCapabilities(network);
                if (caps != null && caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI)) return true;
            }
        } catch (Throwable ignored) {}
        return false;
    }

    private boolean maybeTurnOnWireless() {
        if (!isWirelessDebuggingSupported()) return false;
        if (isWirelessDebuggingOn(context)) return true;
        State snapshot = getState();
        if (!snapshot.autoWireless || !isDeveloperOptionsOn(context) || !onWifi()) return false;
        if (!hasSecureSettings()) {
            synchronized (stateLock) { state.secureSettings = false; }
            publish();
            return false;
        }
        try {
            Settings.Global.putInt(context.getContentResolver(), ADB_WIFI_ENABLED, 1);
            prefs.edit().putBoolean(WIRELESS_BY_APPINE, true).apply();
            scheduleWirelessOff();
            Log.d(TAG, "Turned Wireless debugging on");
            return true;
        } catch (Throwable failure) {
            Log.w(TAG, "Turning Wireless debugging on failed", failure);
            return false;
        }
    }

    private void cancelWirelessOff() {
        if (wirelessOffJob != null) main.removeCallbacks(wirelessOffJob);
        wirelessOffJob = null;
    }

    private void scheduleWirelessOff() {
        cancelWirelessOff();
        int minutes = prefs.getInt("wireless_idle_off_min", DEFAULT_WIRELESS_IDLE_OFF_MIN);
        if (minutes <= 0) return;
        wirelessOffJob = () -> {
            if (!prefs.getBoolean(WIRELESS_BY_APPINE, false)) return;
            prefs.edit().putBoolean(WIRELESS_BY_APPINE, false).apply();
            if (isWirelessDebuggingOn(context) && hasSecureSettings()) {
                try {
                    Settings.Global.putInt(context.getContentResolver(), ADB_WIFI_ENABLED, 0);
                    Log.d(TAG, "Turned Wireless debugging off again (idle)");
                } catch (Throwable ignored) {}
            }
        };
        main.postDelayed(wirelessOffJob, minutes * 60_000L);
    }

    // ---------------- observers ----------------

    private void observeSystemSettings() {
        if (observed) return;
        observed = true;
        try {
            context.getContentResolver().registerContentObserver(
                    Settings.Global.getUriFor(ADB_WIFI_ENABLED), false,
                    new ContentObserver(main) {
                        @Override
                        public void onChange(boolean selfChange) {
                            if (isWirelessDebuggingOn(context)) maybeAutoConnect();
                            else prefs.edit().putBoolean(WIRELESS_BY_APPINE, false).apply();
                        }
                    });
        } catch (Throwable failure) {
            Log.w(TAG, "Cannot watch Wireless debugging", failure);
        }
        try {
            ConnectivityManager manager =
                    (ConnectivityManager) context.getSystemService(Context.CONNECTIVITY_SERVICE);
            if (manager != null) {
                manager.registerNetworkCallback(
                        new NetworkRequest.Builder()
                                .addTransportType(NetworkCapabilities.TRANSPORT_WIFI).build(),
                        new ConnectivityManager.NetworkCallback() {
                            @Override
                            public void onAvailable(Network network) {
                                main.postDelayed(() -> {
                                    if (maybeTurnOnWireless()) maybeAutoConnect();
                                }, 3000);
                            }
                        });
            }
        } catch (Throwable failure) {
            Log.w(TAG, "Cannot watch Wi-Fi", failure);
        }
    }

    // ---------------- adb refresh ----------------

    public void refresh(final boolean quiet) {
        worker.execute(() -> refreshSync(quiet));
    }

    private void refreshSync(boolean quiet) {
        if (!quiet) {
            synchronized (stateLock) { state.refreshing = true; }
            publish();
        }
        try {
            loadAdbState();
        } finally {
            synchronized (stateLock) { state.refreshing = false; }
            publish();
        }
    }

    private void loadAdbState() {
        UbuntuAdb.Result version = UbuntuAdb.exec(context,
                "command -v adb >/dev/null 2>&1 || exit 127; adb version", 25, false, null);
        String output = version.output.trim();
        boolean works = version.exitCode == 0 && output.contains("Android Debug Bridge");
        String broken = null;
        if (!works && version.exitCode != 127) {
            broken = output.isEmpty() ? "adb exited with code " + version.exitCode
                    : output.substring(0, Math.min(600, output.length()));
        }
        synchronized (stateLock) {
            state.adbInstalled = works;
            state.adbBroken = broken;
            state.adbVersion = works ? firstLine(output) : null;
            if (!works) state.devices = new ArrayList<>();
        }
        publish();
        if (!works) return;
        // Server forks and lives on; its own stdio goes to /dev/null so it never holds the pipe open.
        UbuntuAdb.exec(context, "adb start-server >/dev/null 2>&1; true", 20, false, null);
        List<Device> devices = listDevices();
        synchronized (stateLock) { state.devices = devices; }
        publish();
    }

    private List<Device> listDevices() {
        UbuntuAdb.Result result = UbuntuAdb.exec(context, "adb devices", 25, false, null);
        List<Device> devices = new ArrayList<>();
        for (String line : result.output.split("\n")) {
            String value = line.trim();
            if (value.isEmpty() || value.startsWith("List of devices") || value.startsWith("*")) continue;
            String[] parts = value.split("\\s+");
            if (parts.length >= 2) devices.add(new Device(parts[0], parts[1]));
        }
        return devices;
    }

    private static String firstLine(String text) {
        int index = text.indexOf('\n');
        return (index < 0 ? text : text.substring(0, index)).trim();
    }

    public void installAdb() {
        if (getState().installing) return;
        worker.execute(() -> {
            synchronized (stateLock) {
                state.installing = true;
                state.installLog = new ArrayList<>();
                state.installError = null;
            }
            publish();
            appendInstallLog("$ apt-get install adb fastboot");
            if (!UbuntuAdb.isAvailable(context)) {
                synchronized (stateLock) {
                    state.installing = false;
                    state.installError = "Ubuntu RootFS 尚未安装，请先在 Appine 里安装 Ubuntu";
                }
                publish();
                return;
            }
            String command = "export DEBIAN_FRONTEND=noninteractive; "
                    + "dpkg --configure -a >/dev/null 2>&1; apt-get update -q && "
                    + "apt-get install -y -q --no-install-recommends "
                    + "-o Dpkg::Options::=--force-confdef -o Dpkg::Options::=--force-confold adb fastboot";
            UbuntuAdb.Result result = UbuntuAdb.exec(context, command, 1800, true,
                    line -> { if (!line.trim().isEmpty()) appendInstallLog(line); });
            loadAdbState();
            boolean installed = Boolean.TRUE.equals(getState().adbInstalled);
            synchronized (stateLock) {
                state.installing = false;
                state.installError = installed ? null
                        : "安装失败（exit " + result.exitCode + "），检查上面的输出和网络";
            }
            publish();
            if (installed) appendInstallLog("✓ " + (getState().adbVersion == null ? "adb 已安装" : getState().adbVersion));
        });
    }

    private void appendInstallLog(String line) {
        synchronized (stateLock) {
            List<String> log = new ArrayList<>(state.installLog);
            log.add(line);
            while (log.size() > 400) log.remove(0);
            state.installLog = log;
        }
        publish();
    }

    // ---------------- connect ----------------

    public void connect(final Integer port) {
        if (getState().busy != null) return;
        worker.execute(() -> connectSync(port, false));
    }

    public void refreshAndConnect(final boolean quiet) {
        worker.execute(() -> {
            refreshSync(true);
            State snapshot = getState();
            if (!Boolean.TRUE.equals(snapshot.adbInstalled) || snapshot.connectedDevice() != null
                    || !snapshot.pairedOnce || snapshot.busy != null) return;
            if (!isWirelessDebuggingOn(context)) {
                if (!maybeTurnOnWireless() && !quiet) {
                    report("无线调试没有打开，请先打开", true);
                }
                return;
            }
            connectSync(null, quiet);
        });
    }

    public void cancelConnect() {
        synchronized (stateLock) { state.busy = null; }
        publish();
        report("已取消", false);
    }

    private boolean connectSync(Integer port, boolean quiet) {
        try {
            State snapshot = getState();
            if (snapshot.adbInstalled == null) refreshSync(true);
            snapshot = getState();
            if (!Boolean.TRUE.equals(snapshot.adbInstalled)) {
                if (!quiet) report("adb 还没有安装", true);
                return false;
            }
            String host = snapshot.host;
            Integer target = port;
            if (target == null) {
                setBusy("正在查找无线调试端口…");
                int found = MdnsScanner.findPort(context, CONNECT_SERVICE, 25_000);
                if (found <= 0) {
                    if (!quiet) report("找不到无线调试端口，请确认无线调试已打开，并和手机在同一 Wi-Fi", true);
                    return false;
                }
                target = found;
            }
            setBusy("正在连接 " + host + ":" + target + "…");
            // Old ports from an earlier Wireless debugging session show up as offline; drop them first.
            for (Device device : listDevices()) {
                if ("offline".equals(device.state)) {
                    UbuntuAdb.exec(context, "adb disconnect " + quote(device.serial), 10, false, null);
                }
            }
            UbuntuAdb.Result result = UbuntuAdb.exec(context,
                    "adb connect " + quote(host + ":" + target), 30, false, null);
            String output = result.output.trim();
            String lower = output.toLowerCase();
            boolean ok = lower.contains("connected to") && !lower.contains("failed")
                    && !lower.contains("cannot");
            if (ok) {
                report("已连接 " + host + ":" + target, false);
            } else if (!quiet) {
                report(output.isEmpty() ? "adb connect 失败" : output, true);
            }
            synchronized (stateLock) { state.devices = listDevices(); }
            publish();
            return ok;
        } catch (Throwable failure) {
            if (!quiet) report(failure.getMessage() == null ? failure.toString() : failure.getMessage(), true);
            return false;
        } finally {
            setBusy(null);
        }
    }

    private void setBusy(String value) {
        synchronized (stateLock) { state.busy = value; }
        publish();
    }

    public void disconnectAll() {
        worker.execute(() -> {
            UbuntuAdb.exec(context, "adb disconnect", 15, false, null);
            synchronized (stateLock) { state.devices = listDevices(); }
            publish();
            report("已断开", false);
        });
    }

    public void disconnect(final String serial) {
        worker.execute(() -> {
            UbuntuAdb.exec(context,
                    "adb disconnect " + quote(serial == null ? "" : serial), 15, false, null);
            synchronized (stateLock) { state.devices = listDevices(); }
            publish();
            report("已断开 " + serial, false);
        });
    }

    /** For DeviceAccess: ensure a connected device, connecting first when paired. */
    public Device ensureConnectedBlocking() {
        try {
            refreshSync(true);
            Device device = getState().connectedDevice();
            if (device != null) return device;
            State snapshot = getState();
            if (!Boolean.TRUE.equals(snapshot.adbInstalled) || !snapshot.pairedOnce) return null;
            if (!isWirelessDebuggingOn(context)) {
                if (!maybeTurnOnWireless()) return null;
                Thread.sleep(1500);
            }
            connectSync(null, true);
            return getState().connectedDevice();
        } catch (Throwable failure) {
            Log.w(TAG, "ensureConnected failed", failure);
            return null;
        }
    }

    public UbuntuAdb.Result runAdb(Device device, String args, int seconds) {
        return UbuntuAdb.exec(context,
                "adb -s " + quote(device.serial) + " " + args, seconds, false, null);
    }

    public UbuntuAdb.Result deviceShell(Device device, String command, int seconds) {
        return runAdb(device, "shell " + quote(command), seconds);
    }

    public static String quote(String value) {
        if (value == null) return "''";
        return "'" + value.replace("'", "'\\''") + "'";
    }

    // ---------------- pairing ----------------

    public boolean isPairingActive() {
        return pairingActive;
    }

    public void startPairing(final Context activityContext) {
        if (pairingActive) return;
        pairingActive = true;
        setPairing(Pairing.searching());
        try {
            Intent service = new Intent(activityContext, AdbPairingService.class);
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                activityContext.startForegroundService(service);
            } else {
                activityContext.startService(service);
            }
        } catch (Throwable failure) {
            Log.w(TAG, "Cannot start pairing service", failure);
            report("无法启动配对通知：" + failure.getMessage(), true);
        }
        pairingScanner = new MdnsScanner(activityContext);
        pairingScanner.startService(PAIRING_SERVICE, new MdnsScanner.Listener() {
            @Override
            public void onService(String serviceType, int port) {
                Pairing current = getState().pairing;
                if (current.kind != Pairing.Kind.IN_PROGRESS) setPairing(Pairing.ready(port));
            }

            @Override
            public void onError(String message) {
                report(message, true);
            }
        });
        pairingTimeout = () -> {
            Pairing current = getState().pairing;
            if (pairingActive && current.kind != Pairing.Kind.IN_PROGRESS) stopPairing(activityContext);
        };
        main.postDelayed(pairingTimeout, 10 * 60_000L);
    }

    public void stopPairing(Context activityContext) {
        pairingActive = false;
        if (pairingTimeout != null) main.removeCallbacks(pairingTimeout);
        pairingTimeout = null;
        if (pairingScanner != null) {
            pairingScanner.stop();
            pairingScanner = null;
        }
        Pairing current = getState().pairing;
        if (current.kind != Pairing.Kind.PAIRED) setPairing(Pairing.idle());
        try {
            activityContext.stopService(new Intent(activityContext, AdbPairingService.class));
        } catch (Throwable ignored) {}
    }

    /** Takes the notification's text: the 6-digit code, or "port code" when no port was found. */
    public void submitPairingCode(final Context activityContext, String input) {
        List<String> numbers = new ArrayList<>();
        Matcher matcher = DIGITS.matcher(input == null ? "" : input);
        while (matcher.find()) numbers.add(matcher.group());
        Pairing current = getState().pairing;
        Integer knownPort = current.port > 0 ? current.port : null;
        Integer port;
        String code;
        if (numbers.size() >= 2) {
            port = parseInt(numbers.get(0));
            code = numbers.get(1);
        } else if (numbers.size() == 1) {
            port = knownPort;
            code = numbers.get(0);
        } else {
            port = knownPort;
            code = "";
        }
        if (code.length() != 6) {
            setPairing(Pairing.failed("配对码是 6 位数字", knownPort == null ? -1 : knownPort));
            return;
        }
        if (port == null || port <= 0) {
            setPairing(Pairing.failed("还没有找到配对端口，点“开始配对”再试", -1));
            return;
        }
        pair(activityContext, port, code);
    }

    public void pairManually(final Context activityContext, int port, String code) {
        if (getState().pairing.kind == Pairing.Kind.IN_PROGRESS) return;
        pair(activityContext, port, code == null ? "" : code.trim());
    }

    private void pair(final Context activityContext, final int port, final String code) {
        worker.execute(() -> {
            setPairing(Pairing.inProgress(port));
            String host = getState().host;
            UbuntuAdb.Result result = UbuntuAdb.exec(context,
                    "adb pair " + quote(host + ":" + port) + " " + quote(code), 30, false, null);
            String output = result.output.trim();
            if (output.contains("Successfully paired")) {
                prefs.edit().putBoolean("paired_once", true).apply();
                synchronized (stateLock) { state.pairedOnce = true; }
                setPairing(Pairing.paired());
                boolean connected = connectSync(null, true);
                postResult(connected ? "ADB 已连接" : "ADB 已配对",
                        connected ? (getState().connectedDevice() == null ? "现在可以在终端里用 adb"
                                : "已连接 " + getState().connectedDevice().serial + "，现在可以在终端里用 adb")
                                : "配对成功，但还没连上无线调试端口，稍后会自动重试");
                if (!connected) report("已配对，但暂时找不到无线调试端口", true);
                if (pairingActive) stopPairing(activityContext);
            } else if (output.toLowerCase().contains("unknown command")) {
                setPairing(Pairing.failed("这个 adb 太旧，不支持 adb pair。更新 Ubuntu 里的 adb", port));
            } else {
                String reason = lastLine(output);
                setPairing(Pairing.failed("配对失败：" + (reason.isEmpty() ? "adb 没有回应" : reason), port));
            }
        });
    }

    private void setPairing(Pairing pairing) {
        synchronized (stateLock) { state.pairing = pairing; }
        publish();
        if (pairingActive || pairing.kind == Pairing.Kind.IN_PROGRESS) {
            try {
                NotificationManager manager =
                        (NotificationManager) context.getSystemService(Context.NOTIFICATION_SERVICE);
                if (manager != null) manager.notify(PAIRING_NOTIFICATION_ID, pairingNotification());
            } catch (Throwable ignored) {}
        }
    }

    /** Refreshes the foreground notification (called by the pairing service after the code is entered). */
    public void notifyPairingState() {
        try {
            NotificationManager manager =
                    (NotificationManager) context.getSystemService(Context.NOTIFICATION_SERVICE);
            if (manager != null) manager.notify(PAIRING_NOTIFICATION_ID, pairingNotification());
        } catch (Throwable ignored) {}
    }

    private static Integer parseInt(String value) {
        try { return Integer.valueOf(value); } catch (Throwable ignored) { return null; }
    }

    private static String lastLine(String text) {
        String[] lines = text.split("\n");
        for (int i = lines.length - 1; i >= 0; i--) {
            String value = lines[i].trim();
            if (!value.isEmpty()) {
                if (value.startsWith("error: ")) value = value.substring(7);
                return value;
            }
        }
        return "";
    }

    private void maybeAutoConnect() {
        State snapshot = getState();
        if (!snapshot.autoReconnect || !snapshot.pairedOnce) return;
        main.postDelayed(() -> worker.execute(() -> {
            refreshSync(true);
            State current = getState();
            if (!Boolean.TRUE.equals(current.adbInstalled) || current.connectedDevice() != null) return;
            Log.d(TAG, "Wireless debugging is on, reconnecting");
            connectSync(null, true);
        }), 1500);
    }

    // ---------------- notifications ----------------

    private void ensureChannel() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return;
        NotificationManager manager =
                (NotificationManager) context.getSystemService(Context.NOTIFICATION_SERVICE);
        if (manager == null) return;
        NotificationChannel channel = new NotificationChannel(CHANNEL_ID, "ADB 配对",
                NotificationManager.IMPORTANCE_HIGH);
        channel.setDescription("输入无线调试的配对码");
        channel.setShowBadge(false);
        manager.createNotificationChannel(channel);
    }

    public Notification pairingNotification() {
        ensureChannel();
        Pairing pairing = getState().pairing;
        String title;
        String text;
        switch (pairing.kind) {
            case READY:
                title = "已找到配对服务";
                text = "输入 6 位无线调试配对码";
                break;
            case IN_PROGRESS:
                title = "正在配对";
                text = "正在配对 " + getState().host + ":" + pairing.port;
                break;
            case FAILED:
                title = "配对失败";
                text = pairing.message;
                break;
            case PAIRED:
                title = "已配对";
                text = "正在连接…";
                break;
            default:
                title = "等待配对码";
                text = "打开无线调试 → 使用配对码配对设备，然后在这里输入";
                break;
        }
        Intent open = new Intent(context, DeviceAccessActivity.class)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
        PendingIntent content = PendingIntent.getActivity(context, 0, open,
                PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
        NotificationCompat.Builder builder = new NotificationCompat.Builder(context, CHANNEL_ID)
                .setSmallIcon(R.drawable.ic_stat_terminal)
                .setContentTitle(title)
                .setContentText(text)
                .setStyle(new NotificationCompat.MessagingStyle(
                        new Person.Builder().setName("Appine").build())
                        .setConversationTitle("ADB 配对")
                        .addMessage(text, System.currentTimeMillis(),
                                new Person.Builder().setName("Appine").build()))
                .setPriority(NotificationCompat.PRIORITY_HIGH)
                .setCategory(NotificationCompat.CATEGORY_MESSAGE)
                .setOnlyAlertOnce(pairing.kind == Pairing.Kind.SEARCHING
                        || pairing.kind == Pairing.Kind.IN_PROGRESS || pairing.kind == Pairing.Kind.PAIRED)
                .setContentIntent(content)
                .addAction(0, "停止", servicePendingIntent(AdbPairingService.ACTION_STOP, 1, false));
        if (pairing.kind == Pairing.Kind.IN_PROGRESS || pairing.kind == Pairing.Kind.PAIRED) {
            builder.setProgress(0, 0, true);
        } else {
            boolean hasPort = pairing.port > 0;
            RemoteInput input = new RemoteInput.Builder(KEY_PAIRING_CODE)
                    .setLabel(hasPort ? "6 位配对码" : "端口和配对码，例如 37123 123456")
                    .build();
            NotificationCompat.Action action = new NotificationCompat.Action.Builder(
                    0, hasPort ? "输入配对码" : "输入端口和配对码",
                    servicePendingIntent(AdbPairingService.ACTION_CODE, 2, true))
                    .addRemoteInput(input)
                    .setAllowGeneratedReplies(false)
                    .build();
            builder.addAction(action);
        }
        return builder.build();
    }

    private PendingIntent servicePendingIntent(String action, int requestCode, boolean mutable) {
        int flags = PendingIntent.FLAG_UPDATE_CURRENT;
        if (mutable) {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) flags |= PendingIntent.FLAG_MUTABLE;
        } else {
            flags |= PendingIntent.FLAG_IMMUTABLE;
        }
        Intent intent = new Intent(context, AdbPairingService.class).setAction(action);
        return PendingIntent.getService(context, requestCode, intent, flags);
    }

    private void postResult(String title, String text) {
        try {
            ensureChannel();
            NotificationManager manager =
                    (NotificationManager) context.getSystemService(Context.NOTIFICATION_SERVICE);
            if (manager == null) return;
            manager.notify(RESULT_NOTIFICATION_ID, new NotificationCompat.Builder(context, CHANNEL_ID)
                    .setSmallIcon(R.drawable.ic_stat_terminal)
                    .setContentTitle(title)
                    .setContentText(text)
                    .setStyle(new NotificationCompat.BigTextStyle().bigText(text))
                    .setAutoCancel(true)
                    .setTimeoutAfter(30_000)
                    .build());
        } catch (Throwable ignored) {}
    }
}
