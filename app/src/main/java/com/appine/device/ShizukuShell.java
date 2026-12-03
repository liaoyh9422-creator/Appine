package com.appine.device;

import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.ServiceConnection;
import android.content.pm.PackageManager;
import android.net.Uri;
import android.provider.Settings;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;
import android.os.Parcel;
import android.os.ParcelFileDescriptor;
import android.util.Log;

import java.io.InputStream;
import java.io.OutputStream;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;

import rikka.shizuku.Shizuku;

/** Shizuku mode: commands run through Shizuku's shell-user UserService. */
public final class ShizukuShell {
    private static final String TAG = "AppineShizuku";
    public static final String PACKAGE = "moe.shizuku.privileged.api";
    private static final int PERMISSION_REQUEST = 4320;

    private static Context context;
    private static final Object LOCK = new Object();
    private static volatile IBinder service;
    private static ServiceConnection connection;
    private static volatile boolean ready;
    private static volatile boolean installed;
    private static volatile boolean running;
    private static volatile boolean granted;
    private static volatile boolean denied;
    private static volatile boolean tooOld;
    private static volatile int uid = -1;
    private static volatile int version;

    private ShizukuShell() {
    }

    public static synchronized void init(Context value) {
        if (context != null) return;
        context = value.getApplicationContext();
        try {
            Shizuku.addBinderReceivedListenerSticky(ShizukuShell::refresh);
            Shizuku.addBinderDeadListener(() -> {
                service = null;
                ready = false;
                refresh();
            });
            Shizuku.addRequestPermissionResultListener((requestCode, grantResult) -> {
                if (requestCode == PERMISSION_REQUEST) {
                    denied = grantResult != PackageManager.PERMISSION_GRANTED;
                    refresh();
                }
            });
        } catch (Throwable failure) {
            Log.w(TAG, "Shizuku listeners failed", failure);
        }
        refresh();
    }

    public static void refresh() {
        if (context == null) return;
        running = safe(() -> Shizuku.pingBinder(), false);
        // Binder running is stronger proof than a package query, which Android 11+ hides without <queries>.
        installed = isInstalled(context) || running;
        tooOld = running && safe(Shizuku::isPreV11, false);
        granted = running && !tooOld
                && safe(Shizuku::checkSelfPermission, PackageManager.PERMISSION_DENIED)
                == PackageManager.PERMISSION_GRANTED;
        if (granted) denied = false;
        uid = running && !tooOld ? safe(Shizuku::getUid, -1) : -1;
        version = running && !tooOld ? safe(Shizuku::getVersion, 0) : 0;
        ready = running && !tooOld && granted;
    }

    public static boolean isReady() {
        refresh();
        return ready;
    }

    public static String userLabel() {
        if (uid == 0) return "root";
        if (uid == 2000) return "shell";
        return uid < 0 ? "unknown" : "uid " + uid;
    }

    public static boolean requestPermission() {
        refresh();
        if (!running || tooOld) return false;
        if (granted) return true;
        denied = false;
        try {
            Shizuku.requestPermission(PERMISSION_REQUEST);
            return true;
        } catch (Throwable failure) {
            Log.w(TAG, "requestPermission failed", failure);
            return false;
        }
    }

    public static boolean isRunning() {
        refresh();
        return running;
    }

    public static boolean isGranted() {
        refresh();
        return granted;
    }

    public static boolean isTooOld() {
        refresh();
        return tooOld;
    }

    public static int getVersion() {
        refresh();
        return version;
    }

    public static int getUid() {
        refresh();
        return uid;
    }

    public static boolean isDenied() {
        return denied;
    }

    public static String notReadyMessage() {
        refresh();
        if (!installed) return "没有安装 Shizuku。安装并启动后，在设备访问页授权 Appine";
        if (!running) return "Shizuku 没有运行。请打开 Shizuku App 并启动";
        if (tooOld) return "Shizuku 版本太旧，需要 v11 以上";
        if (!granted) {
            return denied ? "Shizuku 权限被拒绝。请再点“授权 Shizuku”，或在 Shizuku 里允许 Appine"
                    : "Appine 还没有 Shizuku 权限。请点“授权 Shizuku”";
        }
        return null;
    }

    public static boolean isInstalled(Context value) {
        try {
            value.getPackageManager().getPackageInfo(PACKAGE, 0);
            return true;
        } catch (Throwable ignored) {
            return false;
        }
    }

    public static void openShizuku(Context value) {
        Intent launch = value.getPackageManager().getLaunchIntentForPackage(PACKAGE);
        if (launch == null && isInstalled(value)) {
            launch = new Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                    Uri.parse("package:" + PACKAGE));
        }
        // Only offer the download page when Shizuku really is not installed and its binder is not running.
        Intent intent = launch != null ? launch
                : new Intent(Intent.ACTION_VIEW, Uri.parse("https://shizuku.rikka.app/download/"));
        try {
            value.startActivity(intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
        } catch (Throwable ignored) {}
    }

    private static Shizuku.UserServiceArgs serviceArgs() {
        long updated = 0;
        try {
            updated = context.getPackageManager().getPackageInfo(context.getPackageName(), 0).lastUpdateTime;
        } catch (Throwable ignored) {}
        boolean debuggable = (context.getApplicationInfo().flags
                & android.content.pm.ApplicationInfo.FLAG_DEBUGGABLE) != 0;
        return new Shizuku.UserServiceArgs(
                new ComponentName(context.getPackageName(), DeviceShellService.class.getName()))
                .tag("appine_device_shell")
                .processNameSuffix("device_shell")
                .daemon(false)
                .debuggable(debuggable)
                .version((int) ((updated / 1000L) % Integer.MAX_VALUE));
    }

    private static IBinder helper() throws Exception {
        synchronized (LOCK) {
            IBinder current = service;
            if (current != null && current.pingBinder()) return current;
            String reason = notReadyMessage();
            if (reason != null) throw new IllegalStateException(reason);
            CompletableFuture<IBinder> future = new CompletableFuture<>();
            ServiceConnection conn = new ServiceConnection() {
                @Override
                public void onServiceConnected(ComponentName name, IBinder binder) {
                    if (binder == null || !binder.pingBinder()) return;
                    service = binder;
                    future.complete(binder);
                }

                @Override
                public void onServiceDisconnected(ComponentName name) {
                    service = null;
                }
            };
            connection = conn;
            new Handler(Looper.getMainLooper()).post(() -> {
                try {
                    Shizuku.bindUserService(serviceArgs(), conn);
                } catch (Throwable failure) {
                    future.completeExceptionally(new IllegalStateException("Shizuku: "
                            + (failure.getMessage() == null ? failure.toString() : failure.getMessage())));
                }
            });
            try {
                IBinder binder = future.get(20, TimeUnit.SECONDS);
                if (binder == null) throw new IllegalStateException("Shizuku 没有返回 helper");
                return binder;
            } catch (java.util.concurrent.TimeoutException timeout) {
                throw new IllegalStateException("Shizuku 20 秒内没有启动 Appine helper");
            }
        }
    }

    public static void stopHelper() {
        ServiceConnection conn = connection;
        connection = null;
        service = null;
        if (conn != null) {
            try { Shizuku.unbindUserService(serviceArgs(), conn, true); } catch (Throwable ignored) {}
        }
    }

    public static DeviceAccess.RunningCommand start(String script) throws Exception {
        IBinder binder = helper();
        Parcel data = Parcel.obtain();
        Parcel reply = Parcel.obtain();
        final int id;
        final ParcelFileDescriptor[] fds;
        try {
            data.writeInterfaceToken(DeviceShellService.DESCRIPTOR);
            data.writeString(script);
            binder.transact(DeviceShellService.TRANSACTION_RUN, data, reply, 0);
            reply.readException();
            id = reply.readInt();
            fds = reply.createTypedArray(ParcelFileDescriptor.CREATOR);
        } finally {
            data.recycle();
            reply.recycle();
        }
        if (fds == null || fds.length < 3) throw new IllegalStateException("Shizuku helper 没有返回管道");
        final InputStream status = new ParcelFileDescriptor.AutoCloseInputStream(fds[2]);
        return new DeviceAccess.RunningCommand() {
            private final OutputStream input = new ParcelFileDescriptor.AutoCloseOutputStream(fds[0]);
            private final InputStream output = new ParcelFileDescriptor.AutoCloseInputStream(fds[1]);

            @Override
            public OutputStream input() {
                return input;
            }

            @Override
            public InputStream output() {
                return output;
            }

            @Override
            public int waitFor() {
                try (java.io.BufferedReader reader = new java.io.BufferedReader(
                        new java.io.InputStreamReader(status))) {
                    String line = reader.readLine();
                    return line == null ? -1 : Integer.parseInt(line.trim());
                } catch (Throwable ignored) {
                    return -1;
                }
            }

            @Override
            public void kill() {
                Parcel data = Parcel.obtain();
                Parcel reply = Parcel.obtain();
                try {
                    data.writeInterfaceToken(DeviceShellService.DESCRIPTOR);
                    data.writeInt(id);
                    binder.transact(DeviceShellService.TRANSACTION_KILL, data, reply, 0);
                } catch (Throwable ignored) {
                } finally {
                    data.recycle();
                    reply.recycle();
                }
            }
        };
    }

    private interface Supplier<T> {
        T get() throws Throwable;
    }

    private static <T> T safe(Supplier<T> supplier, T fallback) {
        try {
            return supplier.get();
        } catch (Throwable ignored) {
            return fallback;
        }
    }
}
