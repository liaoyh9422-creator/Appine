package com.appine.device;

import android.util.Log;

import java.io.BufferedReader;
import java.io.InputStreamReader;
import java.util.Timer;
import java.util.TimerTask;

/** Root mode through the phone's su (Magisk / KernelSU / APatch). */
public final class RootShell {
    private static final String TAG = "AppineRoot";
    private static volatile State state = State.UNKNOWN;

    public enum State { UNKNOWN, CHECKING, GRANTED, DENIED, NO_SU }

    private RootShell() {
    }

    public static void init() {
    }

    public static boolean isGranted() {
        return state == State.GRANTED;
    }

    public static State getState() {
        return state;
    }

    public static State check() {
        state = State.CHECKING;
        Process process = null;
        try {
            process = new ProcessBuilder("su", "-c", "id -u")
                    .redirectErrorStream(true).start();
            process.getOutputStream().close();
            final Process running = process;
            Timer timer = new Timer(true);
            timer.schedule(new TimerTask() {
                @Override
                public void run() {
                    try { running.destroy(); } catch (Throwable ignored) {}
                }
            }, 60_000L);
            StringBuilder output = new StringBuilder();
            try (BufferedReader reader = new BufferedReader(
                    new InputStreamReader(process.getInputStream()))) {
                String line;
                while ((line = reader.readLine()) != null) output.append(line).append('\n');
            }
            int exit = process.waitFor();
            timer.cancel();
            String text = output.toString().trim();
            String last = text.isEmpty() ? "" : text.substring(text.lastIndexOf('\n') + 1).trim();
            state = exit == 0 && "0".equals(last) ? State.GRANTED : State.DENIED;
            Log.i(TAG, "su check exit=" + exit + " output=" + text);
        } catch (Throwable failure) {
            state = State.NO_SU;
            Log.w(TAG, "su not available", failure);
        } finally {
            if (process != null) {
                try { process.destroy(); } catch (Throwable ignored) {}
            }
        }
        return state;
    }

    public static String notReadyMessage() {
        switch (state) {
            case GRANTED:
                return null;
            case NO_SU:
                return "没有找到 su：手机未 Root，或 Root 管理器对 Appine 隐藏了 su";
            case DENIED:
                return "Root 被拒绝。请在 Magisk / KernelSU / APatch 中允许 Appine";
            case CHECKING:
                return "正在检查 Root…";
            case UNKNOWN:
            default:
                return "还没有检查 Root。请先点“检查 Root”";
        }
    }

    public static DeviceAccess.Result run(String command, int seconds) {
        if (state == State.UNKNOWN) check();
        if (state != State.GRANTED) return new DeviceAccess.Result(-1, notReadyMessage());
        Process process = null;
        StringBuilder output = new StringBuilder();
        try {
            process = new ProcessBuilder("su", "-c", command)
                    .redirectErrorStream(true).start();
            final Process running = process;
            Timer timer = new Timer(true);
            timer.schedule(new TimerTask() {
                @Override
                public void run() {
                    try { running.destroy(); } catch (Throwable ignored) {}
                }
            }, seconds * 1000L);
            try (BufferedReader reader = new BufferedReader(
                    new InputStreamReader(process.getInputStream()))) {
                String line;
                while ((line = reader.readLine()) != null) {
                    output.append(line).append('\n');
                    if (output.length() > 4 * 1024 * 1024) break;
                }
            }
            int exit = process.waitFor();
            timer.cancel();
            return new DeviceAccess.Result(exit, output.toString().trim());
        } catch (Throwable failure) {
            return new DeviceAccess.Result(-1, failure.getMessage() == null ? failure.toString() : failure.getMessage());
        } finally {
            if (process != null) {
                try { process.destroy(); } catch (Throwable ignored) {}
            }
        }
    }
}
