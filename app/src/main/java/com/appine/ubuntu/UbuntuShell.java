package com.appine.ubuntu;

import android.content.Context;
import android.util.Log;

import com.appine.core.PRootConfig;
import com.appine.core.PRootEngine;
import com.appine.core.PRootProcess;
import com.appine.environment.EnvironmentVariableResolver;
import com.appine.plugin.PluginEnvironmentResolver;
import com.appine.storage.StorageMountResolver;

import java.io.BufferedReader;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.util.Timer;
import java.util.TimerTask;

/**
 * Runs commands inside the Ubuntu rootfs. GitHub (gh/git) uses this, the same way AntiGem runs
 * gh in its Ubuntu chroot.
 */
public final class UbuntuShell {
    private static final String TAG = "AppineUbuntuShell";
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

    /** A running command; [cancel] kills the whole process tree. */
    public static final class Task {
        private final PRootProcess process;
        private final StringBuilder output = new StringBuilder();
        private final Object outputLock = new Object();
        private volatile boolean cancelled;

        Task(PRootProcess process) {
            this.process = process;
        }

        public InputStream output() {
            return process.getInputStream();
        }

        public OutputStream input() {
            return process.getOutputStream();
        }

        public void closeInput() {
            try { process.getOutputStream().close(); } catch (Throwable ignored) {}
        }

        public void writeInput(String text) {
            try {
                OutputStream stream = process.getOutputStream();
                stream.write(text.getBytes("UTF-8"));
                stream.flush();
            } catch (Throwable ignored) {}
        }

        public int waitFor() throws InterruptedException {
            return process.waitFor();
        }

        public boolean isAlive() {
            try { return process.isAlive(); } catch (Throwable ignored) { return false; }
        }

        public void cancel() {
            cancelled = true;
            try { process.destroyProcessTree(); } catch (Throwable ignored) {}
        }

        public boolean isCancelled() {
            return cancelled;
        }

        void append(String line) {
            synchronized (outputLock) {
                if (output.length() < 2 * 1024 * 1024) output.append(line).append('\n');
            }
        }

        public String outputText() {
            synchronized (outputLock) {
                return output.toString().trim();
            }
        }
    }

    private UbuntuShell() {
    }

    public static boolean isAvailable(Context context) {
        try {
            PRootEngine local = engine(context);
            return local.isInitialized() && local.isUbuntuRootfs();
        } catch (Throwable ignored) {
            return false;
        }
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

    public static Task start(Context context, String command, boolean killOnExit) throws Exception {
        return start(context, command, killOnExit, null);
    }

    public static Task start(Context context, String command, boolean killOnExit,
                             java.util.Map<String, String> extraEnv) throws Exception {
        SandboxTimeZone.ensure(context);
        PRootEngine local = engine(context);
        PRootConfig.Builder builder = new PRootConfig.Builder()
                .setWorkDir("/root")
                .setFakeRoot(true)
                .setExecutable("/bin/sh")
                .addArg("-c")
                .addArg("( " + command + " )")
                .setKillOnExit(killOnExit);
        StorageMountResolver.apply(context, builder);
        EnvironmentVariableResolver.apply(context, builder);
        PluginEnvironmentResolver.apply(context, builder);
        if (extraEnv != null) builder.addEnvs(extraEnv);
        return new Task(local.launch(builder.build()));
    }

    /**
     * Runs [command] and waits. Blocks the calling thread. [killOnExit] false leaves daemons alive.
     */
    public static Result exec(Context context, String command, int timeoutSeconds,
                              boolean killOnExit, LineListener listener) {
        return exec(context, command, timeoutSeconds, killOnExit, listener, null);
    }

    public static Result exec(Context context, String command, int timeoutSeconds,
                              boolean killOnExit, LineListener listener,
                              java.util.Map<String, String> extraEnv) {
        Task task = null;
        try {
            task = start(context, command, killOnExit, extraEnv);
            task.closeInput();
            final Task running = task;
            Timer timer = new Timer(true);
            timer.schedule(new TimerTask() {
                @Override
                public void run() {
                    try { running.cancel(); } catch (Throwable ignored) {}
                }
            }, Math.max(5, timeoutSeconds) * 1000L);
            try (BufferedReader reader = new BufferedReader(
                    new InputStreamReader(task.output()))) {
                String line;
                while ((line = reader.readLine()) != null) {
                    task.append(line);
                    if (listener != null) listener.onLine(line);
                }
            }
            int exit = task.waitFor();
            timer.cancel();
            Log.i(TAG, "shell [" + abbreviate(command) + "] exit=" + exit
                    + " " + abbreviate(task.outputText()));
            return new Result(exit, task.outputText());
        } catch (Throwable failure) {
            Log.e(TAG, "shell failed: " + abbreviate(command), failure);
            String message = failure.getMessage() == null ? failure.toString() : failure.getMessage();
            if (task != null) task.append(message);
            return new Result(-1, task == null ? message : task.outputText());
        }
    }

    private static String abbreviate(String value) {
        if (value == null) return "";
        String oneLine = value.replace('\n', ' ');
        return oneLine.length() > 400 ? oneLine.substring(0, 400) + "…" : oneLine;
    }
}
