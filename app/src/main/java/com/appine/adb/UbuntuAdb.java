package com.appine.adb;

import android.content.Context;
import android.util.Log;

import com.appine.core.PRootConfig;
import com.appine.core.PRootEngine;
import com.appine.core.PRootProcess;
import com.appine.environment.EnvironmentVariableResolver;
import com.appine.plugin.PluginEnvironmentResolver;
import com.appine.storage.StorageMountResolver;

import java.io.BufferedReader;
import java.io.InputStreamReader;
import java.util.Timer;
import java.util.TimerTask;

/**
 * Runs Ubuntu's own adb and fastboot inside the PRoot rootfs, the way AntiGem does in its
 * Ubuntu chroot. Nothing is bundled in the APK: the Install button runs apt-get.
 */
public final class UbuntuAdb {
    private static final String TAG = "AppineUbuntuAdb";
    private static final Object LOCK = new Object();
    private static PRootEngine engine;

    public interface LineListener {
        void onLine(String line);
    }

    public static final class Result {
        public final int exitCode;
        public final String output;

        Result(int exitCode, String output) {
            this.exitCode = exitCode;
            this.output = output == null ? "" : output;
        }

        public boolean ok() {
            return exitCode == 0;
        }
    }

    private UbuntuAdb() {
    }

    private static PRootEngine engine(Context context) {
        synchronized (LOCK) {
            if (engine == null) engine = new PRootEngine(context.getApplicationContext());
            if (!engine.isInitialized() && !engine.initialize()) {
                throw new IllegalStateException("Ubuntu RootFS 尚未安装。请先在 Appine 里安装 Ubuntu。");
            }
            return engine;
        }
    }

    /** True when the Ubuntu rootfs is installed and can run PRoot. */
    public static boolean isAvailable(Context context) {
        try {
            return engine(context).isInitialized() && engine(context).isUbuntuRootfs();
        } catch (Throwable ignored) {
            return false;
        }
    }

    /**
     * Runs [command] in Ubuntu's sh. Blocks until it exits. [killOnExit] false keeps a daemon
     * such as the adb server alive (PRoot without --kill-on-exit).
     */
    public static Result exec(Context context, String command, int timeoutSeconds,
                              boolean killOnExit, LineListener listener) {
        PRootProcess process = null;
        StringBuilder output = new StringBuilder();
        int exitCode = -1;
        try {
            PRootEngine local = engine(context);
            PRootConfig.Builder builder = new PRootConfig.Builder()
                    .setWorkDir("/root")
                    .setFakeRoot(true)
                    .setExecutable("/bin/sh")
                    .addArg("-c")
                    .addArg("( " + command + " ) < /dev/null")
                    .setKillOnExit(killOnExit);
            StorageMountResolver.apply(context, builder);
            EnvironmentVariableResolver.apply(context, builder);
            PluginEnvironmentResolver.apply(context, builder);
            process = local.launch(builder.build());
            final PRootProcess running = process;
            Timer timer = new Timer(true);
            timer.schedule(new TimerTask() {
                @Override
                public void run() {
                    try { running.destroyProcessTree(); } catch (Throwable ignored) {}
                }
            }, Math.max(5, timeoutSeconds) * 1000L);

            try (BufferedReader reader = new BufferedReader(
                    new InputStreamReader(process.getInputStream()))) {
                String line;
                while ((line = reader.readLine()) != null) {
                    if (output.length() < 2 * 1024 * 1024) output.append(line).append('\n');
                    if (listener != null) listener.onLine(line);
                }
            }
            exitCode = process.waitFor();
            timer.cancel();
        } catch (Throwable failure) {
            Log.e(TAG, "adb command failed: " + command, failure);
            output.append(failure.getMessage() == null ? failure.toString() : failure.getMessage());
        } finally {
            if (process != null) {
                try { process.destroy(); } catch (Throwable ignored) {}
            }
        }
        String text = output.toString().trim();
        Log.i(TAG, "adb [" + abbreviate(command) + "] exit=" + exitCode + " " + abbreviate(text));
        return new Result(exitCode, text);
    }

    private static String abbreviate(String value) {
        if (value == null) return "";
        String oneLine = value.replace('\n', ' ');
        return oneLine.length() > 400 ? oneLine.substring(0, 400) + "…" : oneLine;
    }
}
