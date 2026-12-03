package com.appine.device;

import android.content.Context;
import android.content.SharedPreferences;
import android.util.Log;

import com.appine.adb.AdbConnectManager;
import com.appine.adb.UbuntuAdb;

import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.util.Timer;
import java.util.TimerTask;

/** Unified ADB / Shizuku / Root device access, like antigem's DeviceAccess. */
public final class DeviceAccess {
    private static final String TAG = "AppineDeviceAccess";
    private static final String PREFS = "device_access";
    private static final String KEY_MODE = "mode";

    public enum Mode {
        ADB("ADB", "adb"),
        SHIZUKU("Shizuku", "shizuku"),
        ROOT("Root", "root");

        public final String label;
        public final String key;

        Mode(String label, String key) {
            this.label = label;
            this.key = key;
        }

        public static Mode of(String value) {
            for (Mode mode : values()) {
                if (mode.key.equals(value)) return mode;
            }
            return ADB;
        }
    }

    public interface RunningCommand {
        java.io.OutputStream input();
        InputStream output();
        int waitFor();
        void kill();
    }

    public static final class Result {
        public final int exitCode;
        public final String output;

        public Result(int exitCode, String output) {
            this.exitCode = exitCode;
            this.output = output == null ? "" : output;
        }
    }

    private static Context context;
    private static Mode mode = Mode.ADB;

    private DeviceAccess() {
    }

    public static synchronized void init(Context value) {
        if (context != null) return;
        context = value.getApplicationContext();
        AdbConnectManager.init(context);
        SharedPreferences prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
        mode = Mode.of(prefs.getString(KEY_MODE, Mode.ADB.key));
        ShizukuShell.init(context);
        RootShell.init();
    }

    public static Mode getMode() {
        return mode;
    }

    public static void setMode(Context value, Mode next) {
        init(value);
        mode = next;
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
                .edit().putString(KEY_MODE, next.key).apply();
    }

    public static String describe() {
        switch (mode) {
            case SHIZUKU:
                return ShizukuShell.isReady() ? "Shizuku (" + ShizukuShell.userLabel() + ")" : "Shizuku (未就绪)";
            case ROOT:
                return RootShell.isGranted() ? "Root (su)" : "Root (未授权)";
            case ADB:
            default:
                AdbConnectManager adb = AdbConnectManager.get(context);
                AdbConnectManager.Device device = adb.getState().connectedDevice();
                return device == null ? "ADB" : "ADB (" + device.serial + ")";
        }
    }

    public static String notReadyMessage(Context value) {
        init(value);
        switch (mode) {
            case SHIZUKU:
                return ShizukuShell.notReadyMessage();
            case ROOT:
                return RootShell.notReadyMessage();
            case ADB:
            default:
                if (!UbuntuAdb.isAvailable(context)) return "Ubuntu 还没有安装。请先在 Appine 里安装 Ubuntu";
                return hasAdbDevice() ? null : "ADB 未连接。请先在设备访问页配对并连接。";
        }
    }

    public static Result shell(Context value, String command, int seconds) {
        init(value);
        return shell(value, command, seconds, mode);
    }

    public static Result shell(Context value, String command, int seconds, Mode requested) {
        init(value);
        if (command == null || command.trim().isEmpty()) return new Result(2, "空命令");
        if (requested == Mode.ADB) return adbShell(command, seconds);
        if (requested == Mode.SHIZUKU) return shizukuShell(command, seconds);
        return RootShell.run(command, seconds);
    }

    private static Result adbShell(String command, int seconds) {
        AdbConnectManager adb = AdbConnectManager.get(context);
        AdbConnectManager.Device device = adb.ensureConnectedBlocking();
        if (device == null) return new Result(-1, "ADB 未连接。请先在设备访问页配对并连接。");
        UbuntuAdb.Result result = adb.deviceShell(device, command, seconds);
        return new Result(result.exitCode, result.output);
    }

    private static Result shizukuShell(String command, int seconds) {
        RunningCommand running = null;
        ByteArrayOutputStream buffer = new ByteArrayOutputStream();
        try {
            String reason = ShizukuShell.notReadyMessage();
            if (reason != null) return new Result(-1, reason);
            running = ShizukuShell.start(command);
            final RunningCommand active = running;
            Timer timer = new Timer(true);
            timer.schedule(new TimerTask() {
                @Override
                public void run() {
                    try { active.kill(); } catch (Throwable ignored) {}
                }
            }, seconds * 1000L);
            try (InputStream input = running.output()) {
                byte[] chunk = new byte[16 * 1024];
                int read;
                while ((read = input.read(chunk)) >= 0) {
                    if (read > 0) buffer.write(chunk, 0, read);
                    if (buffer.size() > 4 * 1024 * 1024) break;
                }
            }
            int exit = running.waitFor();
            timer.cancel();
            return new Result(exit, buffer.toString("UTF-8"));
        } catch (Throwable failure) {
            Log.e(TAG, "Shizuku shell failed", failure);
            return new Result(-1, failure.getMessage() == null ? failure.toString() : failure.getMessage());
        } finally {
            if (running != null) {
                try { running.output().close(); } catch (Throwable ignored) {}
            }
        }
    }

    private static boolean hasAdbDevice() {
        return AdbConnectManager.get(context).ensureConnectedBlocking() != null;
    }
}
