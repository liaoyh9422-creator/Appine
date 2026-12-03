package com.appine.device;

import android.os.Binder;
import android.os.Parcel;
import android.os.ParcelFileDescriptor;
import android.os.Parcelable;

import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * Shizuku user service: Shizuku starts this Binder in a process of its own as the shell user
 * (or root when Shizuku was started with root). It runs commands with /system/bin/sh.
 */
public class DeviceShellService extends Binder {
    public static final String DESCRIPTOR = "com.appine.device.DeviceShellService";
    public static final int TRANSACTION_DESTROY = 16777115;
    public static final int TRANSACTION_RUN = FIRST_CALL_TRANSACTION + 1;
    public static final int TRANSACTION_KILL = FIRST_CALL_TRANSACTION + 2;
    public static final int TRANSACTION_PING = FIRST_CALL_TRANSACTION + 3;

    private static final class Running {
        final Process process;
        volatile int pid = -1;

        Running(Process process) {
            this.process = process;
        }
    }

    private final ConcurrentHashMap<Integer, Running> running = new ConcurrentHashMap<>();
    private final AtomicInteger nextId = new AtomicInteger(1);

    public DeviceShellService() {
        attachInterface(null, DESCRIPTOR);
    }

    @Override
    public boolean onTransact(int code, Parcel data, Parcel reply, int flags) throws android.os.RemoteException {
        switch (code) {
            case TRANSACTION_DESTROY:
                for (Running run : running.values()) kill(run);
                running.clear();
                if (reply != null) reply.writeNoException();
                return true;
            case TRANSACTION_RUN:
                data.enforceInterface(DESCRIPTOR);
                String script = data.readString();
                try {
                    Object[] started = start(script == null ? "" : script);
                    int id = (Integer) started[0];
                    ParcelFileDescriptor[] fds = (ParcelFileDescriptor[]) started[1];
                    if (reply != null) {
                        reply.writeNoException();
                        reply.writeInt(id);
                        reply.writeTypedArray(fds, Parcelable.PARCELABLE_WRITE_RETURN_VALUE);
                    }
                } catch (Throwable failure) {
                    if (reply != null) reply.writeException(new IllegalStateException(
                            failure.getMessage() == null ? failure.getClass().getSimpleName() : failure.getMessage()));
                }
                return true;
            case TRANSACTION_KILL:
                data.enforceInterface(DESCRIPTOR);
                Running target = running.remove(data.readInt());
                if (target != null) kill(target);
                if (reply != null) reply.writeNoException();
                return true;
            case TRANSACTION_PING:
                if (reply != null) {
                    reply.writeNoException();
                    reply.writeInt(android.os.Process.myUid());
                }
                return true;
            default:
                return super.onTransact(code, data, reply, flags);
        }
    }

    private Object[] start(String script) throws Exception {
        Process process = new ProcessBuilder("/system/bin/sh", "-c", "echo $$\n" + script)
                .redirectErrorStream(true).start();
        Running run = new Running(process);
        int id = nextId.getAndIncrement();
        running.put(id, run);

        ParcelFileDescriptor[] input = ParcelFileDescriptor.createPipe();
        ParcelFileDescriptor[] output = ParcelFileDescriptor.createPipe();
        ParcelFileDescriptor[] status = ParcelFileDescriptor.createPipe();

        Thread inputThread = new Thread(() -> {
            try (InputStream in = new ParcelFileDescriptor.AutoCloseInputStream(input[0])) {
                OutputStream out = process.getOutputStream();
                byte[] buffer = new byte[16 * 1024];
                int read;
                while ((read = in.read(buffer)) >= 0) {
                    if (read > 0) {
                        out.write(buffer, 0, read);
                        out.flush();
                    }
                }
            } catch (Throwable ignored) {
            } finally {
                try { process.getOutputStream().close(); } catch (Throwable ignored) {}
            }
        }, "appine-device-in-" + id);
        inputThread.setDaemon(true);
        inputThread.start();

        Thread outputThread = new Thread(() -> {
            try (OutputStream out = new ParcelFileDescriptor.AutoCloseOutputStream(output[1]);
                 InputStream in = process.getInputStream()) {
                String first = readFirstLine(in);
                Integer pid = parseInt(first.trim());
                if (pid != null) run.pid = pid;
                else if (!first.isEmpty()) out.write((first + "\n").getBytes("UTF-8"));
                byte[] buffer = new byte[16 * 1024];
                int read;
                while ((read = in.read(buffer)) >= 0) {
                    if (read > 0) {
                        out.write(buffer, 0, read);
                        out.flush();
                    }
                }
            } catch (Throwable ignored) {
                kill(run);
            }
            int exit = -1;
            try { exit = process.waitFor(); } catch (Throwable ignored) {}
            running.remove(id);
            try (OutputStream statusOut = new ParcelFileDescriptor.AutoCloseOutputStream(status[1])) {
                statusOut.write((exit + "\n").getBytes("UTF-8"));
            } catch (Throwable ignored) {}
        }, "appine-device-out-" + id);
        outputThread.setDaemon(true);
        outputThread.start();

        return new Object[]{id, new ParcelFileDescriptor[]{input[1], output[0], status[0]}};
    }

    private static void kill(Running run) {
        int pid = run.pid;
        if (pid > 0) {
            try {
                new ProcessBuilder("/system/bin/sh", "-c", "pkill -9 -P " + pid + "; kill -9 " + pid)
                        .redirectErrorStream(true).start().waitFor();
            } catch (Throwable ignored) {}
        }
        try { run.process.destroy(); } catch (Throwable ignored) {}
    }

    public static String readFirstLine(InputStream stream) throws Exception {
        ByteArrayOutputStream line = new ByteArrayOutputStream();
        while (line.size() < 32) {
            int value = stream.read();
            if (value < 0 || value == '\n') break;
            line.write(value);
        }
        return new String(line.toByteArray(), "UTF-8");
    }

    private static Integer parseInt(String value) {
        try { return Integer.valueOf(value); } catch (Throwable ignored) { return null; }
    }
}
